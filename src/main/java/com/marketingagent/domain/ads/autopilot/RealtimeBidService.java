package com.marketingagent.domain.ads.autopilot;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketingagent.domain.ads.AdGroupRepository;
import com.marketingagent.domain.ads.AdKeyword;
import com.marketingagent.domain.ads.AdKeywordRepository;
import com.marketingagent.domain.ads.BidPolicyProperties;
import com.marketingagent.domain.ads.BidRecommendation;
import com.marketingagent.domain.ads.BidRecommendationRepository;
import com.marketingagent.domain.ads.BidStatus;
import com.marketingagent.domain.ads.KeywordStatDailyRepository;
import com.marketingagent.domain.ads.account.AccountScope;
import com.marketingagent.domain.ads.account.AdAccountService;
import com.marketingagent.domain.ads.agentteam.AgentTeamProperties;
import com.marketingagent.domain.ads.agentteam.Lead;
import com.marketingagent.domain.ads.agentteam.LeadRepository;
import com.marketingagent.domain.ads.dto.KeywordAggregate;
import com.marketingagent.domain.ads.autopilot.AutopilotDtos.Action;
import com.marketingagent.domain.ads.autopilot.AutopilotDtos.RunResult;
import com.marketingagent.integration.naver.dto.StatRow;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 실시간 입찰. 낮 동안 1시간마다 키워드 입찰가를 목표 순위에 맞춘다.
 *
 * <p>경쟁사가 입찰가를 바꾸면 같은 입찰가라도 순위가 밀린다. 사람이 하루 종일 볼 수 없으니, 네이버의
 * "목표 순위 추정 입찰가"를 1시간마다 받아 그 값으로 따라간다. 전환 데이터가 없어도 동작하므로 막 시작한
 * 업체도 바로 쓸 수 있다.
 *
 * <p>지키는 선:
 * <ul>
 *   <li>키워드가 속한 캠페인의 클릭 1회 최대 금액({@link AutopilotGoals#ceiling})을 절대 넘지 않는다. 근거가 없으면 아무것도 바꾸지 않는다.</li>
 *   <li>한 번에 바꾸는 폭은 입찰 정책의 1회 변동폭 안이다. 1시간마다 조금씩 따라간다.</li>
 *   <li>오늘 예산을 너무 빨리 쓰고 있으면(월 한도 기준) 입찰가를 낮춰 속도를 늦춘다.</li>
 *   <li>최근 7일 안에 전환 효율 기준으로 바꾼 키워드는 그 판단을 존중해 건드리지 않는다.</li>
 *   <li>최근 30일 안에 문의가 난 키워드는 최대 금액을 1.5배까지 더 준다(잘 되는 키워드는 순위를 지킨다).</li>
 *   <li>최근 14일 클릭이 15회 이상인데 문의가 없는 키워드는 목표 입찰가를 20% 낮춘다.</li>
 *   <li>운영을 맡긴 계정은 목표 순위 입찰가가 최대 금액의 1.5배를 넘는 키워드를 끈다(비싼 키워드는 운영하지 않음).</li>
 * </ul>
 */
@Slf4j
@Service
public class RealtimeBidService {

    static final String TYPE_REALTIME = "실시간 입찰";
    private static final int MAX_CHANGES_PER_RUN = 30;
    private static final int ESTIMATE_CHUNK = 50;
    private static final int RESPECT_EFFICIENCY_DAYS = 7;
    static final int RESPECT_LAUNCH_DAYS = 7;
    static final String LAUNCH_PREFIX = "[새 광고]";
    static final String PROPOSAL_PREFIX = "[키워드 제안]";
    private static final double FAST_PACE = 1.3;
    private static final double SLOW_DOWN = 0.85;
    private static final double STOP_PACE = 0.7;
    static final String TYPE_EXPENSIVE = "비싼 키워드 중지";
    static final int LEAD_DAYS = 30;
    static final double LEAD_BOOST = 1.5;
    static final int WASTE_DAYS = 14;
    static final long WASTE_MIN_CLICKS = 15;
    static final double WASTE_CUT = 0.8;
    static final double EXPENSIVE_RATIO = 1.5;
    static final int MAX_PAUSES_PER_RUN = 10;

    private final AutopilotSettingsRepository settingsRepository;
    private final AutopilotRunRepository runRepository;
    private final AdKeywordRepository keywordRepository;
    private final AdGroupRepository adGroupRepository;
    private final BidRecommendationRepository recommendationRepository;
    private final KeywordStatDailyRepository statRepository;
    private final AdAccountService accountService;
    private final AutopilotService autopilotService;
    private final AutopilotGoals goals;
    private final BidPolicyProperties policy;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate tx;
    private final LeadRepository leadRepository;
    private final AgentTeamProperties agentTeamProperties;

    public RealtimeBidService(AutopilotSettingsRepository settingsRepository, AutopilotRunRepository runRepository,
            AdKeywordRepository keywordRepository, AdGroupRepository adGroupRepository,
            BidRecommendationRepository recommendationRepository, KeywordStatDailyRepository statRepository,
            AdAccountService accountService, AutopilotService autopilotService, AutopilotGoals goals,
            BidPolicyProperties policy, ObjectMapper objectMapper, PlatformTransactionManager transactionManager,
            LeadRepository leadRepository, AgentTeamProperties agentTeamProperties) {
        this.leadRepository = leadRepository;
        this.agentTeamProperties = agentTeamProperties;
        this.settingsRepository = settingsRepository;
        this.runRepository = runRepository;
        this.keywordRepository = keywordRepository;
        this.adGroupRepository = adGroupRepository;
        this.recommendationRepository = recommendationRepository;
        this.statRepository = statRepository;
        this.accountService = accountService;
        this.autopilotService = autopilotService;
        this.goals = goals;
        this.policy = policy;
        this.objectMapper = objectMapper;
        this.tx = new TransactionTemplate(transactionManager);
    }

    /** 배치에서 부른다. 자동 운영과 실시간 입찰을 모두 켠 계정만 돈다. 바꾼 것이 있을 때만 기록한다. */
    public Optional<RunResult> runIfEnabled(Long accountId) {
        AccountScope scope = accountService.scope(accountId);
        AutopilotSettings settings = settingsRepository.findByAdAccountId(scope.id()).orElse(null);
        if (settings == null || !settings.isEnabled() || !settings.isRealtimeBids()) {
            return Optional.empty();
        }
        return Optional.of(run(scope.id(), false));
    }

    /** @param preview true 면 계산만 하고 바꾸지도 기록하지도 않는다 */
    public RunResult run(Long accountId, boolean preview) {
        AccountScope scope = accountService.scope(accountId);
        AutopilotSettings settings = settingsRepository.findByAdAccountId(scope.id()).orElse(null);
        boolean dry = autopilotService.recordOnly(scope.id());
        String idle = preview ? AutopilotService.STATUS_PREVIEW
                : dry ? AutopilotService.STATUS_DRY_RUN : AutopilotService.STATUS_APPLIED;
        List<Action> actions = new ArrayList<>();
        List<String> notes = new ArrayList<>();

        AutopilotGoals.Ceiling ceiling = goals.ceiling(scope.id(), settings);
        int targetRank = settings != null ? settings.getTargetRank() : 3;
        if (!ceiling.any()) {
            notes.add("클릭 1회 최대 금액을 정할 근거가 없어 입찰가를 건드리지 않았습니다. 목표 상담을 마치거나 자동 운영 설정에서 최대 금액을 정해 주세요.");
            return finish(scope, preview, dry, actions, notes);
        }

        List<AdKeyword> keywords = keywordRepository.findByAdAccountId(scope.id()).stream()
                // 네이버 ID 가 없는 키워드는 조회·변경 요청에 넣으면 네이버가 요청 전체를 거부한다(11001)
                .filter(k -> k.getNccKeywordId() != null && !k.getNccKeywordId().isBlank())
                .filter(k -> k.getStatus() == null || !k.getStatus().toUpperCase().contains("PAUSE"))
                .filter(k -> !"DELETED".equalsIgnoreCase(k.getStatus()))
                .toList();
        if (keywords.isEmpty()) {
            notes.add("노출 중인 키워드가 없습니다.");
            return finish(scope, preview, dry, actions, notes);
        }

        Set<String> respected = recentlyTunedByEfficiency(scope.id());
        Set<String> launched = recentlyLaunched(scope.id());
        double pace = paceFactor(scope, keywords, notes);
        Map<String, Long> groupBids = new HashMap<>();
        adGroupRepository.findByAdAccountIdOrderByNameAsc(scope.id())
                .forEach(g -> groupBids.put(g.getNccAdgroupId(), g.getBidAmt() != null ? g.getBidAmt() : 0L));

        Map<String, Long> estimates = estimates(scope, keywords, targetRank, notes);
        Set<String> converting = convertingKeys(scope.id());
        Map<String, Long> clicks = recentClicks(scope.id());
        boolean delegated = agentTeamProperties.delegated(scope.id());
        int changed = 0;
        int skipped = 0;
        int pausedCount = 0;
        for (AdKeyword k : keywords) {
            if (respected.contains(k.getNccKeywordId()) || launched.contains(k.getKeyword().replace(" ", ""))) {
                continue;
            }
            Long estimate = estimates.get(k.getKeyword());
            long current = Boolean.TRUE.equals(k.getUseGroupBidAmt()) || k.getBidAmt() == null
                    ? groupBids.getOrDefault(k.getNccAdgroupId(), 0L)
                    : k.getBidAmt();
            // 사이트(캠페인)마다 남는 돈이 달라 키워드가 속한 캠페인의 최대 금액을 쓴다
            long baseCpc = ceiling.of(k.getNccAdgroupId());
            if (current <= 0 || baseCpc <= 0) {
                continue;
            }
            boolean hasLead = converting.contains(k.getNccKeywordId()) || converting.contains(norm(k.getKeyword()));
            long maxCpc = hasLead ? Math.min(policy.maxBid(), roundTo10(baseCpc * LEAD_BOOST)) : baseCpc;
            if (delegated && !hasLead && estimate != null && estimate > baseCpc * EXPENSIVE_RATIO) {
                if (pausedCount < MAX_PAUSES_PER_RUN) {
                    pausedCount++;
                    actions.add(pauseExpensive(scope, k, estimate, targetRank, baseCpc, preview, dry, idle));
                }
                continue;
            }
            boolean wasting = !hasLead && clicks.getOrDefault(k.getNccKeywordId(), 0L) >= WASTE_MIN_CLICKS;
            long goal = estimate != null && estimate > 0 ? Math.min(estimate, maxCpc) : Math.min(current, maxCpc);
            if (wasting) {
                goal = Math.round(goal * WASTE_CUT);
            }
            long desired = roundTo10(goal * pace);
            long step = Math.max(10, Math.round(current * policy.maxChangeRate()));
            long next = Math.max(current - step, Math.min(current + step, desired));
            next = Math.max(policy.minBid(), Math.min(policy.maxBid(), Math.min(maxCpc, roundTo10(next))));
            if (Math.abs(next - current) < Math.max(10, current * 0.03)) {
                continue;
            }
            if (changed >= MAX_CHANGES_PER_RUN) {
                skipped++;
                continue;
            }
            changed++;
            String status = idle;
            long applied = next;
            if (!preview && !dry) {
                try {
                    applied = scope.client().updateKeywordBid(k.getNccKeywordId(), k.getNccAdgroupId(), k.getKeyword(), next);
                    long finalApplied = applied;
                    tx.executeWithoutResult(s -> keywordRepository.findByAdAccountIdAndNccKeywordId(scope.id(), k.getNccKeywordId())
                            .ifPresent(found -> found.update(found.getKeyword(), found.getStatus(), finalApplied, false)));
                } catch (RuntimeException e) {
                    log.error("실시간 입찰 변경 실패: {}", k.getKeyword(), e);
                    status = AutopilotService.STATUS_FAILED;
                }
            }
            String why = reason(estimate, targetRank, maxCpc, pace, current > maxCpc);
            if (hasLead) {
                why = "최근 문의가 난 키워드라 최대 금액을 " + won(maxCpc) + "까지 줍니다. " + why;
            } else if (wasting) {
                why = String.format("최근 %d일 클릭 %d회에 문의가 없어 20%% 낮춥니다. ", WASTE_DAYS,
                        clicks.getOrDefault(k.getNccKeywordId(), 0L)) + why;
            }
            actions.add(new Action(TYPE_REALTIME, k.getKeyword(), won(current), won(applied), why, status));
        }
        if (skipped > 0) {
            notes.add(String.format("바꿀 키워드가 %d개 더 있지만 한 번에 %d개까지만 바꿔 다음 시간에 이어서 맞춥니다.",
                    skipped, MAX_CHANGES_PER_RUN));
        }
        return finish(scope, preview, dry, actions, notes);
    }

    /**
     * 오늘 쓴 돈이 월 한도로 계산한 오늘 몫보다 빠르게 나가면 입찰가를 낮춘다.
     * 오늘 실적을 못 받거나 월 한도가 없으면 1(그대로).
     */
    private double paceFactor(AccountScope scope, List<AdKeyword> keywords, List<String> notes) {
        long cap = autopilotService.monthlyCap(scope.id());
        if (cap <= 0) {
            return 1.0;
        }
        LocalDate today = LocalDate.now();
        LocalDate yesterday = today.minusDays(1);
        long spentMonth = 0;
        if (today.getDayOfMonth() > 1) {
            for (var row : statRepository.aggregateByKeyword(scope.id(), today.withDayOfMonth(1), yesterday)) {
                spentMonth += row.salesAmt() != null ? row.salesAmt() : 0;
            }
        }
        int remainingDays = today.lengthOfMonth() - today.getDayOfMonth() + 1;
        long todayAllowed = Math.max(0, cap - spentMonth) / remainingDays;
        long spentToday;
        try {
            spentToday = scope.client().dailyStats(keywords.stream().map(AdKeyword::getNccKeywordId).toList(), today, today)
                    .stream().mapToLong(StatRow::salesAmt).sum();
        } catch (RuntimeException e) {
            return 1.0;
        }
        LocalTime now = LocalTime.now();
        double elapsed = Math.max(0.1, (now.getHour() * 60 + now.getMinute()) / 1440.0);
        if (todayAllowed <= 0 || spentToday >= todayAllowed) {
            notes.add(String.format("오늘 쓸 몫 %,d원을 이미 다 썼습니다(오늘 %,d원). 입찰가를 30%% 낮춰 지출 속도를 줄입니다.",
                    todayAllowed, spentToday));
            return STOP_PACE;
        }
        double expected = todayAllowed * elapsed;
        if (spentToday > expected * FAST_PACE) {
            notes.add(String.format("오늘 지출(%,d원)이 이 시간까지 쓸 몫(%,d원)보다 빠릅니다. 입찰가를 15%% 낮춰 하루 예산이 저녁 전에 바닥나지 않게 합니다.",
                    spentToday, Math.round(expected)));
            return SLOW_DOWN;
        }
        return 1.0;
    }

    private Map<String, Long> estimates(AccountScope scope, List<AdKeyword> keywords, int rank, List<String> notes) {
        Map<String, Long> result = new HashMap<>();
        List<String> texts = keywords.stream().map(AdKeyword::getKeyword).distinct().toList();
        for (int i = 0; i < texts.size(); i += ESTIMATE_CHUNK) {
            try {
                result.putAll(scope.client().estimateBidForPosition(
                        texts.subList(i, Math.min(texts.size(), i + ESTIMATE_CHUNK)), rank, "MOBILE"));
            } catch (RuntimeException e) {
                log.warn("목표 순위 추정 입찰가 조회 실패: {}", e.getMessage());
                notes.add("네이버 추정 입찰가를 일부 받지 못해 그 키워드는 최대 금액 넘는 것만 낮췄습니다.");
            }
        }
        return result;
    }

    /** 최근 30일 안에 광고로 들어온 문의의 키워드(네이버 키워드 ID 와 공백 뺀 키워드 글자). */
    private Set<String> convertingKeys(Long accountId) {
        Set<String> keys = new HashSet<>();
        for (Lead lead : leadRepository.findByAdAccountIdAndReceivedAtGreaterThanEqualOrderByReceivedAtDesc(
                accountId, LocalDateTime.now().minusDays(LEAD_DAYS))) {
            if (lead.getNccKeywordId() != null && !lead.getNccKeywordId().isBlank()) {
                keys.add(lead.getNccKeywordId());
            }
            if (lead.getKeyword() != null && !lead.getKeyword().isBlank()) {
                keys.add(norm(lead.getKeyword()));
            }
        }
        return keys;
    }

    /** 최근 14일(어제까지) 키워드별 클릭 수. */
    private Map<String, Long> recentClicks(Long accountId) {
        Map<String, Long> map = new HashMap<>();
        LocalDate today = LocalDate.now();
        for (KeywordAggregate row : statRepository.aggregateByKeyword(accountId, today.minusDays(WASTE_DAYS), today.minusDays(1))) {
            if (row.nccKeywordId() != null) {
                map.merge(row.nccKeywordId(), row.clkCnt() != null ? row.clkCnt() : 0L, Long::sum);
            }
        }
        return map;
    }

    /** 목표 순위 입찰가가 최대 금액보다 한참 비싼 키워드를 끈다. 싸게 살 수 없는 클릭은 사지 않는다. */
    private Action pauseExpensive(AccountScope scope, AdKeyword k, long estimate, int rank, long maxCpc,
            boolean preview, boolean dry, String idle) {
        String status = idle;
        if (!preview && !dry) {
            try {
                scope.client().setKeywordPaused(k.getNccKeywordId(), k.getNccAdgroupId(), true);
                tx.executeWithoutResult(s -> keywordRepository.findByAdAccountIdAndNccKeywordId(scope.id(), k.getNccKeywordId())
                        .ifPresent(found -> found.update(found.getKeyword(), "PAUSED", found.getBidAmt(), found.getUseGroupBidAmt())));
            } catch (RuntimeException e) {
                log.error("비싼 키워드 중지 실패: {}", k.getKeyword(), e);
                status = AutopilotService.STATUS_FAILED;
            }
        }
        return new Action(TYPE_EXPENSIVE, k.getKeyword(), "노출", "중지",
                String.format("지금 %d위에 오르려면 약 %,d원이 필요해 클릭 1회 최대 %,d원보다 한참 비쌉니다. 싼 키워드만 운영합니다.",
                        rank, estimate, maxCpc), status);
    }

    static String norm(String keyword) {
        return keyword == null ? "" : keyword.replace(" ", "").toLowerCase();
    }

    /** 최근 7일 안에 전환 효율 기준으로 바꾼 키워드. 그 판단이 결과를 낼 때까지 실시간 입찰은 손대지 않는다. */
    /**
     * 새 광고 시작이나 키워드 분석·제안 화면에서 분석(검색량·클릭률·입찰가별 예측)으로 입찰가를 정한 키워드.
     * 실제 노출·클릭이 쌓일 때까지(RESPECT_LAUNCH_DAYS) 순위 추정가로 끌고 가지 않는다.
     */
    private Set<String> recentlyLaunched(Long accountId) {
        Set<String> names = new HashSet<>();
        LocalDate today = LocalDate.now();
        for (AutopilotRun run : runRepository.findByAdAccountIdAndPreviewFalseAndDryRunFalseAndRunDateBetweenOrderByIdAsc(
                accountId, today.minusDays(RESPECT_LAUNCH_DAYS), today)) {
            if (run.getSummary() == null
                    || (!run.getSummary().startsWith(LAUNCH_PREFIX) && !run.getSummary().startsWith(PROPOSAL_PREFIX))) {
                continue;
            }
            try {
                RunResult result = objectMapper.readValue(run.getContentJson(), RunResult.class);
                result.actions().stream()
                        .filter(a -> ("키워드 추가".equals(a.type()) || "입찰가 변경".equals(a.type()))
                                && AutopilotService.STATUS_APPLIED.equals(a.status()))
                        .forEach(a -> names.add(a.target().replace(" ", "")));
            } catch (Exception e) {
                // 읽지 못한 기록은 건너뛴다
            }
        }
        return names;
    }

    private Set<String> recentlyTunedByEfficiency(Long accountId) {
        Set<String> ids = new HashSet<>();
        recommendationRepository.findByAdAccountIdAndStatusAndDecidedAtAfter(accountId, BidStatus.APPLIED,
                        LocalDateTime.now().minusDays(RESPECT_EFFICIENCY_DAYS))
                .stream().map(BidRecommendation::getNccKeywordId).forEach(ids::add);
        return ids;
    }

    private RunResult finish(AccountScope scope, boolean preview, boolean dry, List<Action> actions, List<String> notes) {
        String summary = "[실시간] " + AutopilotService.summary(actions, preview, dry);
        RunResult draft = new RunResult(null, preview, dry, summary, actions, notes, LocalDateTime.now());
        if (preview || actions.isEmpty()) {
            return draft;
        }
        AutopilotRun saved = tx.execute(s -> runRepository.save(
                new AutopilotRun(scope.id(), LocalDate.now(), false, dry, summary, toJson(draft))));
        log.info("실시간 입찰: 계정 {} {}", scope.id(), summary);
        return new RunResult(saved.getId(), false, dry, summary, actions, notes, draft.ranAt());
    }

    private static String reason(Long estimate, int rank, long maxCpc, double pace, boolean overCeiling) {
        StringBuilder sb = new StringBuilder();
        if (overCeiling) {
            return String.format("지금 입찰가가 클릭 1회 최대 %,d원을 넘어서 바로 최대 금액으로 내립니다. "
                    + "이보다 비싸게 클릭을 사면 문의가 와도 손해입니다.", maxCpc);
        }
        if (estimate != null && estimate > 0) {
            sb.append(String.format("지금 %d위에 오르려면 약 %,d원이 필요합니다.", rank, estimate));
            if (estimate > maxCpc) {
                sb.append(String.format(" 클릭 1회 최대 %,d원을 넘어서 최대 금액까지만 씁니다.", maxCpc));
            }
        } else {
            sb.append(String.format("클릭 1회 최대 %,d원을 넘지 않게 맞춥니다.", maxCpc));
        }
        if (pace < 1.0) {
            sb.append(" 오늘 지출 속도가 빨라 조금 낮췄습니다.");
        }
        sb.append(" 한 번에 크게 바꾸지 않고 1시간마다 나눠서 따라갑니다.");
        return sb.toString();
    }

    private static long roundTo10(double value) {
        return Math.round(value / 10.0) * 10;
    }

    private static String won(long amount) {
        return String.format("%,d원", amount);
    }

    private String toJson(RunResult result) {
        try {
            return objectMapper.writeValueAsString(result);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("실시간 입찰 기록을 저장하지 못했습니다", e);
        }
    }
}
