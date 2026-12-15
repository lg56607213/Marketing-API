package com.marketingagent.domain.ads.launch;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketingagent.domain.ads.AdCampaignRepository;
import com.marketingagent.domain.ads.AdKeywordRepository;
import com.marketingagent.domain.ads.AdSyncService;
import com.marketingagent.domain.ads.BidPolicyProperties;
import com.marketingagent.domain.ads.account.AccountScope;
import com.marketingagent.domain.ads.account.AdAccountService;
import com.marketingagent.domain.ads.autopilot.AutopilotDtos.Action;
import com.marketingagent.domain.ads.autopilot.AutopilotDtos.RunResult;
import com.marketingagent.domain.ads.autopilot.AutopilotRun;
import com.marketingagent.domain.ads.autopilot.AutopilotRunRepository;
import com.marketingagent.domain.ads.autopilot.AutopilotService;
import com.marketingagent.integration.naver.SearchAdClient;
import com.marketingagent.integration.naver.SearchAdClient.BusinessChannel;
import com.marketingagent.integration.naver.dto.NccAdgroup;
import com.marketingagent.integration.naver.dto.NccCampaign;
import com.marketingagent.integration.naver.dto.NccKeyword;
import com.marketingagent.integration.naver.dto.PerformanceEstimate;
import com.marketingagent.integration.naver.dto.RelatedKeyword;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.net.URI;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 계획 파일대로 새 광고(광고그룹 · 소재 · 키워드)를 네이버에 만들고, 캠페인의 손익 기준을 저장한다.
 *
 * <p>여러 번 돌려도 같은 결과가 되게 만든다. 같은 이름의 광고그룹이 있으면 새로 만들지 않고, 소재가 있으면 소재를 더 넣지 않고,
 * 이미 있는 키워드는 다시 넣지 않는다. 서버가 기록만 하는 상태(dry-run·지켜보기)면 네이버에는 아무것도 바꾸지 않는다.
 * 만든 뒤에는 동기화해서 자동 운영(실시간 입찰·키워드 관리)이 바로 이 그룹을 함께 맡게 한다.
 */
@Slf4j
@Service
public class AdLaunchService {

    static final String TYPE_ADGROUP = "광고그룹 생성";
    static final String TYPE_AD = "소재 생성";
    /** 자동 운영의 키워드 추가와 같은 종류로 남겨, 30일 넘게 클릭이 없으면 자동 정리 대상이 되게 한다. */
    static final String TYPE_KEYWORD = "키워드 추가";
    static final String TYPE_ANALYSIS = "키워드 분석";
    static final String LAUNCH_PREFIX = "[새 광고]";
    static final String TYPE_BID = "입찰가 변경";
    static final String TYPE_DELETE = "키워드 삭제";
    static final String TYPE_PAUSE = "키워드 중지";
    static final String TYPE_RESUME = "키워드 재개";
    static final String TYPE_AD_DELETE = "소재 삭제";
    static final String TYPE_GROUP_PAUSE = "광고그룹 중지";
    static final String TYPE_CAMPAIGN_RESUME = "캠페인 재개";
    private static final int TARGET_RANK = 3;
    private static final int HEADLINE_MAX = 15;
    private static final int DESCRIPTION_MAX = 45;

    private final AdAccountService accountService;
    private final AdSyncService syncService;
    private final AdCampaignRepository campaignRepository;
    private final AdKeywordRepository keywordRepository;
    private final KeywordProposalService proposalService;
    private final AutopilotRunRepository runRepository;
    private final AutopilotService autopilotService;
    private final BidPolicyProperties policy;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate tx;

    public AdLaunchService(AdAccountService accountService, AdSyncService syncService,
            AdCampaignRepository campaignRepository, AdKeywordRepository keywordRepository,
            KeywordProposalService proposalService, AutopilotRunRepository runRepository,
            AutopilotService autopilotService, BidPolicyProperties policy, ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager) {
        this.accountService = accountService;
        this.syncService = syncService;
        this.campaignRepository = campaignRepository;
        this.keywordRepository = keywordRepository;
        this.proposalService = proposalService;
        this.runRepository = runRepository;
        this.autopilotService = autopilotService;
        this.policy = policy;
        this.objectMapper = objectMapper;
        this.tx = new TransactionTemplate(transactionManager);
    }

    /** 호출부가 {@code SystemTask} 범위를 열어야 한다. */
    public RunResult launch(LaunchPlan plan) {
        AccountScope scope = accountService.scope(plan.accountId());
        SearchAdClient client = scope.client();
        boolean dry = autopilotService.recordOnly(scope.id());
        String idle = dry ? AutopilotService.STATUS_DRY_RUN : AutopilotService.STATUS_APPLIED;
        List<Action> actions = new ArrayList<>();
        List<String> notes = new ArrayList<>();

        NccCampaign campaign = client.listCampaigns().stream()
                .filter(c -> c.name() != null && c.name().trim().equalsIgnoreCase(plan.campaignName().trim()))
                .findFirst().orElse(null);
        if (campaign == null) {
            notes.add("네이버에 '" + plan.campaignName() + "' 캠페인이 없어 광고를 만들지 않았습니다.");
            return finish(scope.id(), dry, actions, notes);
        }

        // 1) 광고그룹: 같은 이름이 있으면 그대로 쓴다
        String adgroupId = client.listAdgroups(campaign.nccCampaignId()).stream()
                .filter(g -> g.name() != null && plan.adgroupName().trim().equals(g.name().trim()))
                .map(NccAdgroup::nccAdgroupId)
                .findFirst().orElse(null);
        if (adgroupId == null) {
            if (dry) {
                actions.add(new Action(TYPE_ADGROUP, plan.adgroupName(), "없음", "만들 예정",
                        "캠페인 " + campaign.name() + " / 연결 " + plan.landingUrl(), idle));
                notes.add("서버가 기록만 하는 상태라 네이버에는 만들지 않았습니다.");
                return finish(scope.id(), dry, actions, notes);
            }
            if (plan.siteUrl() == null || plan.siteUrl().isBlank()) {
                notes.add("광고그룹 '" + plan.adgroupName() + "'이 캠페인 " + campaign.name()
                        + "에 없고, 사이트 주소가 없어 새로 만들지 않았습니다.");
                return finish(scope.id(), dry, actions, notes);
            }
            BusinessChannel channel = siteChannel(client, plan, notes);
            if (channel == null) {
                return finish(scope.id(), dry, actions, notes);
            }
            NccAdgroup created = client.createAdgroup(campaign.nccCampaignId(), plan.adgroupName(), channel.id(),
                    Math.max(policy.minBid(), plan.groupBid()));
            adgroupId = created.nccAdgroupId();
            actions.add(new Action(TYPE_ADGROUP, plan.adgroupName(), "없음", won(plan.groupBid()) + " 기본 입찰",
                    "캠페인 " + campaign.name() + "에 새 광고그룹을 만들었습니다. 사이트 " + channel.key(), idle));
        }

        if (!dry) {
            // 새 그룹은 검색 매체에만 노출한다(콘텐츠 매체 제외). 실패해도 나머지는 진행한다
            try {
                client.ensureSearchOnlyMedia(adgroupId);
            } catch (RuntimeException e) {
                log.error("노출 매체를 검색만으로 맞추지 못했습니다: {}", plan.adgroupName(), e);
            }
            if (Boolean.TRUE.equals(plan.pauseOtherAdgroups())) {
                pauseOtherAdgroups(client, campaign, adgroupId, plan, actions, idle);
            }
        }

        // 2) 소재: 같은 제목이 없는 것만 넣는다(실패한 소재는 다음 실행에서 다시 시도된다)
        if (!dry && Boolean.TRUE.equals(plan.pruneAds()) && plan.ads() != null && !plan.ads().isEmpty()) {
            // 계획에 없는 제목의 소재를 지워 자리를 만든다(그룹당 소재 수 제한)
            Set<String> wanted = new HashSet<>();
            plan.ads().forEach(a -> wanted.add(a.headline()));
            for (SearchAdClient.AdRef ad : client.listAds(adgroupId)) {
                if (wanted.contains(ad.headline())) {
                    continue;
                }
                String status = idle;
                try {
                    client.deleteAd(ad.id());
                } catch (RuntimeException e) {
                    log.error("소재 삭제 실패: {}", ad.headline(), e);
                    status = AutopilotService.STATUS_FAILED;
                }
                actions.add(new Action(TYPE_AD_DELETE, ad.headline(), "노출 중", "삭제",
                        "계획에 없는 소재라 지웁니다. 운영 계획 파일로 바꿈", status));
            }
        }
        if (!dry) {
            Set<String> headlines = new HashSet<>(client.listAdHeadlines(adgroupId));
            for (LaunchPlan.TextAd ad : plan.ads() != null ? plan.ads() : List.<LaunchPlan.TextAd>of()) {
                if (headlines.contains(ad.headline())) {
                    continue;
                }
                if (ad.headline().length() > HEADLINE_MAX || ad.description().length() > DESCRIPTION_MAX) {
                    notes.add("소재 글자 수가 너무 길어 넣지 않았습니다: " + ad.headline());
                    continue;
                }
                String status = idle;
                try {
                    client.createTextAd(adgroupId, ad.headline(), ad.description(), plan.landingUrl());
                } catch (RuntimeException e) {
                    log.error("새 광고 소재 생성 실패: {}", ad.headline(), e);
                    status = AutopilotService.STATUS_FAILED;
                }
                actions.add(new Action(TYPE_AD, ad.headline(), "없음", "검수 대기", ad.description(), status));
            }
        }

        // 2-1) 이미 있는 키워드 켜기·끄기. 계획에 적은 이름과 같은 것만 건드린다
        if (!dry) {
            switchKeywords(client, adgroupId, plan, actions, idle);
        }

        if (plan.analysis() != null) {
            // 3) 키워드: 데이터로 고르고 입찰가를 정해 그룹을 그 결과에 맞춘다
            if (dry) {
                notes.add("서버가 기록만 하는 상태라 키워드 분석을 반영하지 않았습니다.");
            } else {
                analyzeAndApply(scope, plan, campaign.nccCampaignId(), adgroupId, actions, notes);
            }
            resumeCampaign(client, campaign, adgroupId, plan, dry, actions, notes, idle);
            return saveEconomicsAndFinish(scope, plan, campaign.nccCampaignId(), dry, actions, notes);
        }

        // 3) 키워드: 없는 것만, 목표 순위 추정가로 하되 최대 금액을 넘지 않게
        Set<String> existing = new HashSet<>();
        if (!dry) {
            client.listKeywords(adgroupId).forEach(k -> existing.add(normalize(k.keyword())));
        }
        List<String> missing = new ArrayList<>();
        for (String k : new LinkedHashSet<>(plan.keywords() != null ? plan.keywords() : List.<String>of())) {
            String keyword = k.replace(" ", "").trim();
            if (!keyword.isEmpty() && existing.add(normalize(keyword))) {
                missing.add(keyword);
            }
        }
        long cap = plan.maxCpc() != null && plan.maxCpc() > 0 ? plan.maxCpc() : policy.maxBid();
        Map<String, Long> estimates = Map.of();
        if (!missing.isEmpty()) {
            try {
                estimates = client.estimateBidForPosition(missing, TARGET_RANK, "MOBILE");
            } catch (RuntimeException e) {
                notes.add("순위별 예상 입찰가를 받지 못해 그룹 기본 입찰가로 넣었습니다.");
            }
        }
        for (String keyword : missing) {
            Long estimate = estimates.get(keyword);
            Long bid = estimate != null && estimate > 0
                    ? Math.max(policy.minBid(), Math.min(cap, roundTo10(estimate)))
                    : null;
            String status = idle;
            if (!dry) {
                try {
                    // 하나가 거절돼도 나머지는 들어가게 한 개씩 넣는다
                    client.createKeywords(adgroupId, List.of(new SearchAdClient.NewKeyword(keyword, bid)));
                } catch (RuntimeException e) {
                    log.error("새 광고 키워드 추가 실패: {}", keyword, e);
                    status = AutopilotService.STATUS_FAILED;
                }
            }
            actions.add(new Action(TYPE_KEYWORD, keyword, "광고그룹 " + plan.adgroupName(),
                    bid != null ? won(bid) : "그룹 입찰가",
                    estimate != null && estimate > 0
                            ? String.format("새 광고 시작 키워드. %d위 예상 입찰가 %,d원, 클릭 1회 최대 %,d원 안에서 넣습니다.",
                                    TARGET_RANK, estimate, cap)
                            : "새 광고 시작 키워드. 예상 입찰가가 없어 그룹 기본 입찰가로 넣습니다.",
                    status));
        }

        resumeCampaign(client, campaign, adgroupId, plan, dry, actions, notes, idle);
        return saveEconomicsAndFinish(scope, plan, campaign.nccCampaignId(), dry, actions, notes);
    }

    /** 같은 캠페인의 다른 광고그룹 중 켜져 있는 것을 끈다. 이 그룹에만 광고비를 쓰게 하려는 것이다. */
    private void pauseOtherAdgroups(SearchAdClient client, NccCampaign campaign, String adgroupId, LaunchPlan plan,
            List<Action> actions, String idle) {
        for (NccAdgroup g : client.listAdgroups(campaign.nccCampaignId())) {
            if (adgroupId.equals(g.nccAdgroupId()) || Boolean.TRUE.equals(g.userLock())) {
                continue;
            }
            String status = idle;
            try {
                client.setAdgroupPaused(g.nccAdgroupId(), true);
            } catch (RuntimeException e) {
                log.error("광고그룹 중지 실패: {}", g.name(), e);
                status = AutopilotService.STATUS_FAILED;
            }
            actions.add(new Action(TYPE_GROUP_PAUSE, g.name(), "노출 중", "중지",
                    "광고그룹 " + plan.adgroupName() + " 에만 광고비를 쓰도록 꺼 둡니다. 운영 계획 파일로 바꿈", status));
        }
    }

    /**
     * 꺼져 있는 캠페인을 다시 켠다. 이 그룹에 켜진 키워드가 하나도 없으면 켜지 않는다(광고할 것이 없는 채로 켜지 않게).
     * 다른 그룹을 끄라고 했는데 아직 켜진 그룹이 남아 있어도 켜지 않는다(끄지 못한 그룹에 광고비가 나가지 않게).
     */
    private void resumeCampaign(SearchAdClient client, NccCampaign campaign, String adgroupId, LaunchPlan plan,
            boolean dry, List<Action> actions, List<String> notes, String idle) {
        if (dry || !Boolean.TRUE.equals(plan.resumeCampaign()) || !Boolean.TRUE.equals(campaign.userLock())) {
            return;
        }
        boolean hasLiveKeyword = client.listKeywords(adgroupId).stream()
                .anyMatch(k -> !Boolean.TRUE.equals(k.userLock()));
        if (!hasLiveKeyword) {
            notes.add("광고그룹 '" + plan.adgroupName() + "'에 켜진 키워드가 없어 캠페인을 다시 켜지 않았습니다.");
            return;
        }
        if (Boolean.TRUE.equals(plan.pauseOtherAdgroups())) {
            boolean otherLive = client.listAdgroups(campaign.nccCampaignId()).stream()
                    .anyMatch(g -> !adgroupId.equals(g.nccAdgroupId()) && !Boolean.TRUE.equals(g.userLock()));
            if (otherLive) {
                notes.add("꺼야 할 다른 광고그룹이 아직 켜져 있어 캠페인을 다시 켜지 않았습니다.");
                return;
            }
        }
        String status = idle;
        try {
            client.setCampaignPaused(campaign.nccCampaignId(), false);
        } catch (RuntimeException e) {
            log.error("캠페인 재개 실패: {}", campaign.name(), e);
            status = AutopilotService.STATUS_FAILED;
        }
        actions.add(new Action(TYPE_CAMPAIGN_RESUME, campaign.name(), "중지됨", "노출 재개",
                "광고그룹 " + plan.adgroupName() + " 로 광고를 다시 시작합니다. 운영 계획 파일로 바꿈", status));
    }

    private void switchKeywords(SearchAdClient client, String adgroupId, LaunchPlan plan, List<Action> actions,
            String idle) {
        Set<String> pause = normalizedSet(plan.pauseKeywords());
        Set<String> resume = normalizedSet(plan.resumeKeywords());
        if (pause.isEmpty() && resume.isEmpty()) {
            return;
        }
        for (NccKeyword k : client.listKeywords(adgroupId)) {
            String key = normalize(k.keyword());
            boolean locked = Boolean.TRUE.equals(k.userLock());
            Boolean target = pause.contains(key) && !locked ? Boolean.TRUE
                    : resume.contains(key) && locked ? Boolean.FALSE : null;
            if (target == null) {
                continue;
            }
            String status = idle;
            try {
                client.setKeywordPaused(k.nccKeywordId(), adgroupId, target);
            } catch (RuntimeException e) {
                log.error("키워드 {} 실패: {}", target ? "중지" : "재개", k.keyword(), e);
                status = AutopilotService.STATUS_FAILED;
            }
            actions.add(new Action(target ? TYPE_PAUSE : TYPE_RESUME, k.keyword(), target ? "노출 중" : "중지됨",
                    target ? "중지" : "노출 재개", "광고그룹 " + plan.adgroupName() + " · 운영 계획 파일로 바꿈", status));
        }
    }

    private static Set<String> normalizedSet(List<String> keywords) {
        Set<String> set = new HashSet<>();
        if (keywords != null) {
            keywords.forEach(k -> set.add(normalize(k.replace(" ", "").trim())));
        }
        return set;
    }

    /**
     * 키워드 분석·제안({@link KeywordProposalService})으로 키워드와 입찰가를 정하고, 추천안을 그대로 그룹에 반영한다.
     * 화면에서는 사용자가 표에서 고르지만, 계획 파일은 추천안을 그대로 쓴다.
     */
    private void analyzeAndApply(AccountScope scope, LaunchPlan plan, String nccCampaignId, String adgroupId,
            List<Action> actions, List<String> notes) {
        LaunchPlan.Analysis a = plan.analysis();
        List<String> hints = new ArrayList<>(a.hints() != null ? a.hints() : List.of());
        if (plan.keywords() != null) {
            hints.addAll(plan.keywords());
        }
        ProposalDtos.Proposal proposal = proposalService.analyze(scope.id(), new ProposalDtos.ProposalRequest(
                nccCampaignId, adgroupId, hints, a.focusAny(), a.requireAny(), a.audienceTerms(), a.excludeWords(),
                plan.breakEvenCpa() != null ? plan.breakEvenCpa() : 0, plan.maxCpc() != null ? plan.maxCpc() : 0,
                plan.monthlyBudget() != null ? plan.monthlyBudget() : 0,
                a.assumedCvr() > 0 ? a.assumedCvr() * 100 : 0, a.maxKeywords()));
        notes.addAll(proposal.insights());
        for (ProposalDtos.Item i : proposal.items()) {
            actions.add(new Action(TYPE_ANALYSIS, i.keyword(),
                    String.format("월 검색 %,d · 클릭률 %.1f%% · 경쟁 %s", i.monthlySearches(), i.ctrPct(), i.competition()),
                    i.recommendedBid() > 0 ? String.format("%,d원 (월 %,d클릭)", i.recommendedBid(), i.clicks()) : "넣지 않음",
                    i.reason(), "분석"));
        }
        List<ProposalDtos.ApplyItem> chosen = proposal.items().stream()
                .filter(i -> i.recommendedBid() > 0)
                .map(i -> new ProposalDtos.ApplyItem(i.keyword(), i.recommendedBid()))
                .toList();
        if (chosen.isEmpty()) {
            notes.add("추천할 키워드가 없어 그룹을 바꾸지 않았습니다.");
            return;
        }
        RunResult applied = proposalService.applyTo(scope,
                new ProposalDtos.ApplyRequest(adgroupId, chosen, !Boolean.FALSE.equals(plan.prune())), LAUNCH_PREFIX);
        notes.add("반영: " + applied.summary());
    }

    private RunResult saveEconomicsAndFinish(AccountScope scope, LaunchPlan plan, String nccCampaignId, boolean dry,
            List<Action> actions, List<String> notes) {
        // 4) 캠페인 손익 기준 저장 + 동기화 (자동 운영이 바로 이 그룹을 맡게)
        if (!dry) {
            try {
                syncService.syncAccount(scope.account(), 1);
            } catch (RuntimeException e) {
                log.error("새 광고 시작 후 동기화 실패(다음 일 배치에서 다시 받습니다)", e);
            }
        }
        if (Boolean.FALSE.equals(plan.saveEconomics())) {
            return finish(scope.id(), dry, actions, notes);
        }
        tx.executeWithoutResult(s -> campaignRepository.findByAdAccountIdAndNccCampaignId(scope.id(), nccCampaignId)
                .ifPresentOrElse(c -> c.changeEconomics(plan.breakEvenCpa(), plan.maxCpc(), plan.businessNote()),
                        () -> notes.add("캠페인이 아직 DB 에 없어 손익 기준을 저장하지 못했습니다. 동기화 후 다시 실행하세요.")));
        return finish(scope.id(), dry, actions, notes);
    }

    /** 사이트 주소의 도메인이 같은 웹사이트 비즈채널. 없으면 새로 등록한다. */
    private BusinessChannel siteChannel(SearchAdClient client, LaunchPlan plan, List<String> notes) {
        String host = host(plan.siteUrl());
        for (BusinessChannel c : client.listBusinessChannels()) {
            if ("SITE".equalsIgnoreCase(c.type()) && host.equals(host(c.key()))) {
                return c;
            }
        }
        try {
            BusinessChannel created = client.createSiteChannel(host, plan.siteUrl());
            notes.add("사이트 " + host + " 를 비즈채널로 새로 등록했습니다. 네이버 검수가 끝나면 광고가 노출됩니다.");
            return created;
        } catch (RuntimeException e) {
            log.error("비즈채널 등록 실패: {}", plan.siteUrl(), e);
            notes.add("사이트 " + host + " 비즈채널이 없고 등록도 실패해 광고그룹을 만들지 못했습니다. "
                    + "네이버 광고 관리 > 정보 관리 > 비즈채널 관리에서 사이트를 등록해 주세요.");
            return null;
        }
    }

    static String host(String url) {
        if (url == null || url.isBlank()) {
            return "";
        }
        try {
            String withScheme = url.contains("://") ? url : "https://" + url;
            String h = URI.create(withScheme.trim()).getHost();
            return h == null ? "" : h.toLowerCase(Locale.ROOT).replaceFirst("^www\\.", "");
        } catch (IllegalArgumentException e) {
            return "";
        }
    }

    private RunResult finish(Long accountId, boolean dry, List<Action> actions, List<String> notes) {
        String summary = LAUNCH_PREFIX + " " + AutopilotService.summary(actions, false, dry);
        RunResult draft = new RunResult(null, false, dry, summary, actions, notes, LocalDateTime.now());
        if (actions.isEmpty()) {
            log.info("새 광고 시작: 계정 {} 바꿀 것 없음 {}", accountId, notes);
            return draft;
        }
        String json;
        try {
            json = objectMapper.writeValueAsString(draft);
        } catch (Exception e) {
            json = "{}";
        }
        String content = json;
        AutopilotRun saved = tx.execute(s -> runRepository.save(
                new AutopilotRun(accountId, LocalDate.now(), false, dry, summary, content)));
        log.info("새 광고 시작: 계정 {} {} {}", accountId, summary, notes);
        return new RunResult(saved.getId(), false, dry, summary, actions, notes, draft.ranAt());
    }

    private static long roundTo10(long value) {
        return Math.round(value / 10.0) * 10;
    }

    private static String won(long amount) {
        return String.format("%,d원", amount);
    }

    private static String normalize(String keyword) {
        return keyword == null ? "" : keyword.replace(" ", "").toLowerCase(Locale.ROOT);
    }
}
