package com.marketingagent.domain.ads.control;

import com.marketingagent.common.exception.BadRequestException;
import com.marketingagent.domain.ads.AdCampaignRepository;
import com.marketingagent.domain.ads.account.AccountScope;
import com.marketingagent.domain.ads.account.AdAccountService;
import com.marketingagent.domain.ads.autopilot.AutopilotService;
import com.marketingagent.domain.ads.control.AdControlDtos.AdgroupView;
import com.marketingagent.domain.ads.control.AdControlDtos.CampaignView;
import com.marketingagent.domain.ads.control.AdControlDtos.KeywordBid;
import com.marketingagent.domain.ads.control.AdControlDtos.NewAdgroup;
import com.marketingagent.domain.ads.control.AdControlDtos.NewAdgroupResult;
import com.marketingagent.domain.ads.control.AdControlDtos.Overview;
import com.marketingagent.domain.ads.control.AdControlDtos.TextAd;
import com.marketingagent.integration.naver.SearchAdClient;
import com.marketingagent.integration.naver.SearchAdClient.BusinessChannel;
import com.marketingagent.integration.naver.dto.NccAdgroup;
import com.marketingagent.integration.naver.dto.NccCampaign;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 사람이 직접 광고를 켜고 끄는 기능. 저장해 둔 값이 아니라 네이버의 지금 상태를 읽고 바꾼다.
 *
 * <p>새 광고그룹은 항상 꺼진 채로 만든다. 입찰가를 직접 정한 값 그대로 넣고, 자동 추천은 쓰지 않는다.
 */
@Service
public class AdControlService {

    private static final Logger log = LoggerFactory.getLogger(AdControlService.class);
    static final int HEADLINE_MAX = 15;
    static final int DESCRIPTION_MAX = 45;
    static final int MAX_ADS = 5;
    static final long MIN_BID = 70;
    static final long MAX_BID = 100_000;
    static final long MIN_DAILY_BUDGET = 1_000;
    static final long MAX_DAILY_BUDGET = 1_000_000;

    private final AdAccountService accountService;
    private final AdCampaignRepository campaignRepository;
    private final AutopilotService autopilotService;
    private final TransactionTemplate tx;

    public AdControlService(AdAccountService accountService, AdCampaignRepository campaignRepository,
            AutopilotService autopilotService, PlatformTransactionManager transactionManager) {
        this.accountService = accountService;
        this.campaignRepository = campaignRepository;
        this.autopilotService = autopilotService;
        this.tx = new TransactionTemplate(transactionManager);
    }

    public Overview overview(Long accountId) {
        AccountScope scope = accountService.scope(accountId);
        SearchAdClient client = scope.client();
        List<CampaignView> campaigns = client.listCampaigns().stream()
                .map(c -> new CampaignView(c.nccCampaignId(), c.name(), locked(c.userLock()), c.status(),
                        orZero(c.dailyBudget()),
                        client.listAdgroups(c.nccCampaignId()).stream()
                                .map(g -> new AdgroupView(g.nccAdgroupId(), g.name(), locked(g.userLock()), g.status(),
                                        orZero(g.bidAmt()), client.listKeywords(g.nccAdgroupId()).size()))
                                .toList()))
                .toList();
        return new Overview(client.bizmoneyBalance(), autopilotService.recordOnly(scope.id()), campaigns);
    }

    public void setCampaignPaused(Long accountId, String campaignId, boolean paused) {
        AccountScope scope = writable(accountId);
        NccCampaign campaign = requireCampaign(scope.client(), campaignId);
        scope.client().setCampaignPaused(campaignId, paused);
        // 새벽 차단이 끈 표시가 남아 있으면 사람이 끈 캠페인을 아침에 다시 켠다. 사람이 누른 뒤에는 표시를 지운다
        tx.executeWithoutResult(s -> campaignRepository.findByAdAccountIdAndNccCampaignId(scope.id(), campaignId)
                .ifPresent(c -> c.markNightPaused(false)));
        log.info("캠페인 {}: 계정 {} {}", paused ? "끔" : "켬", scope.id(), campaign.name());
    }

    public void setDailyBudget(Long accountId, String campaignId, long amount) {
        if (amount < MIN_DAILY_BUDGET || amount > MAX_DAILY_BUDGET || amount % 10 != 0) {
            throw new BadRequestException("하루 한도는 1,000원부터 1,000,000원까지 10원 단위로 넣어 주세요.");
        }
        AccountScope scope = writable(accountId);
        NccCampaign campaign = requireCampaign(scope.client(), campaignId);
        scope.client().updateCampaignDailyBudget(campaignId, amount);
        log.info("하루 한도 변경: 계정 {} {} {}원", scope.id(), campaign.name(), amount);
    }

    public void setAdgroupPaused(Long accountId, String campaignId, String adgroupId, boolean paused) {
        AccountScope scope = writable(accountId);
        requireCampaign(scope.client(), campaignId);
        NccAdgroup group = scope.client().listAdgroups(campaignId).stream()
                .filter(g -> adgroupId.equals(g.nccAdgroupId()))
                .findFirst()
                .orElseThrow(() -> new BadRequestException("이 캠페인의 광고그룹이 아닙니다."));
        scope.client().setAdgroupPaused(adgroupId, paused);
        log.info("광고그룹 {}: 계정 {} {}", paused ? "끔" : "켬", scope.id(), group.name());
    }

    public NewAdgroupResult createAdgroup(Long accountId, NewAdgroup req) {
        validate(req);
        AccountScope scope = writable(accountId);
        SearchAdClient client = scope.client();
        requireCampaign(client, req.campaignId());
        if (client.listAdgroups(req.campaignId()).stream().anyMatch(g -> req.name().trim().equals(g.name()))) {
            throw new BadRequestException("같은 이름의 광고그룹이 이미 있습니다: " + req.name());
        }
        String host = host(req.siteUrl());
        BusinessChannel channel = client.listBusinessChannels().stream()
                .filter(c -> "SITE".equalsIgnoreCase(c.type()) && host.equals(host(c.key())))
                .findFirst()
                .orElseThrow(() -> new BadRequestException("네이버에 등록된 사이트가 아닙니다: " + req.siteUrl()));

        String adgroupId = client.createAdgroup(req.campaignId(), req.name().trim(), channel.id(), req.groupBid())
                .nccAdgroupId();
        try {
            // 키워드와 소재를 넣기 전에 먼저 끈다. 끄지 못하면 아무것도 넣지 않는다(노출될 것이 없다)
            client.setAdgroupPaused(adgroupId, true);
        } catch (RuntimeException e) {
            throw new BadRequestException("광고그룹을 꺼 두지 못해 키워드와 소재를 넣지 않았습니다. 빈 그룹 '"
                    + req.name() + "'이 남아 있습니다.");
        }

        List<String> failures = new ArrayList<>();
        attempt(failures, "검색 매체만 노출", () -> client.ensureSearchOnlyMedia(adgroupId));
        int restricted = 0;
        for (String word : distinct(req.restricted())) {
            restricted += attempt(failures, "제외 키워드 " + word,
                    () -> client.addRestrictedKeywords(adgroupId, List.of(word), "KEYWORD_PLUS_RESTRICT"));
        }
        int ads = 0;
        for (TextAd ad : req.ads()) {
            ads += attempt(failures, "소재 " + ad.headline(),
                    () -> client.createTextAd(adgroupId, ad.headline(), ad.description(), req.landingUrl()));
        }
        int keywords = 0;
        for (KeywordBid k : req.keywords()) {
            String word = k.keyword().replace(" ", "");
            keywords += attempt(failures, "키워드 " + word, () -> {
                if (client.createKeywords(adgroupId, List.of(new SearchAdClient.NewKeyword(word, k.bid()))).isEmpty()) {
                    throw new IllegalStateException("네이버가 키워드를 받지 않았습니다");
                }
            });
        }
        log.info("광고그룹 생성(꺼진 상태): 계정 {} {} 키워드 {} 소재 {} 실패 {}", scope.id(), req.name(), keywords, ads,
                failures.size());
        return new NewAdgroupResult(adgroupId, keywords, ads, restricted, failures);
    }

    private static int attempt(List<String> failures, String what, Runnable work) {
        try {
            work.run();
            return 1;
        } catch (RuntimeException e) {
            log.error("{} 실패", what, e);
            failures.add(what);
            return 0;
        }
    }

    private static void validate(NewAdgroup req) {
        if (blank(req.campaignId()) || blank(req.name())) {
            throw new BadRequestException("캠페인과 광고그룹 이름을 넣어 주세요.");
        }
        if (host(req.siteUrl()).isEmpty() || !host(req.siteUrl()).equals(host(req.landingUrl()))) {
            throw new BadRequestException("연결 주소는 사이트와 같은 도메인이어야 합니다.");
        }
        requireBid(req.groupBid(), "그룹 기본 입찰가");
        if (req.keywords() == null || req.keywords().isEmpty() || req.ads() == null || req.ads().isEmpty()) {
            throw new BadRequestException("키워드와 소재를 하나 이상 넣어 주세요.");
        }
        Set<String> seen = new HashSet<>();
        for (KeywordBid k : req.keywords()) {
            if (blank(k.keyword()) || !seen.add(k.keyword().replace(" ", "").toUpperCase(Locale.ROOT))) {
                throw new BadRequestException("비어 있거나 겹치는 키워드가 있습니다: " + k.keyword());
            }
            requireBid(k.bid(), k.keyword());
        }
        if (req.ads().size() > MAX_ADS) {
            throw new BadRequestException("소재는 광고그룹마다 " + MAX_ADS + "개까지입니다.");
        }
        for (TextAd ad : req.ads()) {
            if (blank(ad.headline()) || ad.headline().length() > HEADLINE_MAX
                    || blank(ad.description()) || ad.description().length() > DESCRIPTION_MAX) {
                throw new BadRequestException("소재는 제목 15자, 설명 45자까지입니다: " + ad.headline());
            }
        }
    }

    private static void requireBid(long bid, String what) {
        if (bid < MIN_BID || bid > MAX_BID || bid % 10 != 0) {
            throw new BadRequestException("입찰가는 70원부터 100,000원까지 10원 단위입니다: " + what);
        }
    }

    /** 시험 운영(기록만) 상태에서는 바뀐 것처럼 보이지 않게 막는다. */
    private AccountScope writable(Long accountId) {
        AccountScope scope = accountService.scope(accountId);
        if (autopilotService.recordOnly(scope.id())) {
            throw new BadRequestException("서버가 기록만 하는 상태라 네이버에 반영하지 않았습니다.");
        }
        return scope;
    }

    private static NccCampaign requireCampaign(SearchAdClient client, String campaignId) {
        return client.listCampaigns().stream()
                .filter(c -> c.nccCampaignId().equals(campaignId))
                .findFirst()
                .orElseThrow(() -> new BadRequestException("이 계정의 캠페인이 아닙니다."));
    }

    private static List<String> distinct(List<String> words) {
        return words == null ? List.of()
                : words.stream().filter(w -> !blank(w)).map(w -> w.replace(" ", "")).distinct().toList();
    }

    static String host(String url) {
        if (blank(url)) {
            return "";
        }
        try {
            String host = URI.create(url.contains("://") ? url : "https://" + url).getHost();
            return host == null ? "" : host.toLowerCase(Locale.ROOT).replaceFirst("^www\\.", "");
        } catch (IllegalArgumentException e) {
            return "";
        }
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static boolean locked(Boolean userLock) {
        return Boolean.TRUE.equals(userLock);
    }

    private static long orZero(Long v) {
        return v != null ? v : 0;
    }
}
