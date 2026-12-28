package com.marketingagent.domain.ads.agentteam;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketingagent.ai.AiProvider;
import com.marketingagent.ai.AiRequest;
import com.marketingagent.ai.stub.StubAiProvider;
import com.marketingagent.domain.ads.AdCampaignRepository;
import com.marketingagent.domain.ads.AdGroup;
import com.marketingagent.domain.ads.AdGroupRepository;
import com.marketingagent.domain.ads.AdKeywordRepository;
import com.marketingagent.domain.ads.BidPolicyProperties;
import com.marketingagent.domain.ads.account.AccountScope;
import com.marketingagent.domain.ads.account.AdAccountService;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.ActionRecord;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.BudgetAdvice;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.CampaignFacts;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.DayFact;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.CompetitorFact;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.KeywordFact;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.QueryFact;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.RunListItem;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.RunResult;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.TeamReport;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.Totals;
import com.marketingagent.domain.ads.report.ReportMailer;
import com.marketingagent.domain.ads.report.ReportSettings;
import com.marketingagent.domain.ads.report.ReportSettingsRepository;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 마케팅 에이전트 팀. 정해진 시각마다 캠페인(사업)별 근거 수치를 모으고, 기획팀·마케팅팀·자금관리팀이 보고하면
 * 총괄기획자가 종합해 무엇을 실행할지 정하고 실행한 뒤 메일로 보고한다.
 *
 * <p>지키는 선:
 * <ul>
 *   <li>숫자는 코드가 계산하고 AI 는 판단과 글만 쓴다. 예산 금액은 {@link BudgetAdvisor} 규칙이 정하고 총괄은 적용 여부만 고른다.</li>
 *   <li>키워드 중지·제외는 코드가 고른 후보 안에서만, 한 번에 중지 5개·제외 10개까지.</li>
 *   <li>캠페인 삭제·일예산 증액 폭 확대 같은 일은 하지 않는다. 입찰가는 기존 실시간 입찰(매시간)이 맡는다.</li>
 *   <li>서버가 dry-run 이면 판단과 기록만 하고 네이버에는 반영하지 않는다.</li>
 *   <li>AI 를 쓸 수 없으면 규칙만으로 예산 판단을 적용하고, 그 사실을 보고에 적는다.</li>
 * </ul>
 */
@Slf4j
@Service
public class AgentTeamService {

    static final String TYPE_BUDGET = "일예산";
    static final String TYPE_PAUSE = "키워드 중지";
    static final String TYPE_EXCLUDE = "제외 키워드";
    static final String TYPE_MAX_CPC = "입찰 상한";
    static final String TYPE_NIGHT = "새벽 차단";
    static final String TYPE_ADD = "키워드 추가";
    static final String TYPE_MEDIA = "검색 매체만";
    static final int MAX_ADDS = 10;
    static final long MIN_MAX_CPC = 300;
    static final long MAX_MAX_CPC = 20_000;
    static final String APPLIED = "반영됨";
    static final String DRY = "기록만";
    static final String FAILED = "실패";
    static final String SKIPPED = "건너뜀";
    /** 키워드는 모바일 이 순위 안에 드는 입찰가가 상한 이하일 때만 운영한다(최저 단가로 최고 효율). */
    static final int TARGET_RANK = 4;
    static final int MAX_PAUSES = 5;
    static final int MAX_EXCLUDES = 10;
    static final int PAUSE_MIN_CLICKS = 5;
    static final long PAUSE_MIN_COST = 30_000;
    static final long EXCLUDE_MIN_COST = 3_000;

    private final AdAccountService accountService;
    private final CampaignFactsService factsService;
    private final AgentTeamRunRepository runRepository;
    private final AdCampaignRepository campaignRepository;
    private final AdGroupRepository adgroupRepository;
    private final AdKeywordRepository keywordRepository;
    private final ReportSettingsRepository reportSettingsRepository;
    private final ReportMailer mailer;
    private final AgentTeamMail mail;
    private final AiProvider aiProvider;
    private final BidPolicyProperties policy;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate tx;
    private final AgentTeamProperties properties;

    public AgentTeamService(AdAccountService accountService, CampaignFactsService factsService,
            AgentTeamRunRepository runRepository, AdCampaignRepository campaignRepository,
            AdGroupRepository adgroupRepository, AdKeywordRepository keywordRepository,
            ReportSettingsRepository reportSettingsRepository, ReportMailer mailer, AgentTeamMail mail,
            AiProvider aiProvider, BidPolicyProperties policy, ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager, AgentTeamProperties properties) {
        this.properties = properties;
        this.accountService = accountService;
        this.factsService = factsService;
        this.runRepository = runRepository;
        this.campaignRepository = campaignRepository;
        this.adgroupRepository = adgroupRepository;
        this.keywordRepository = keywordRepository;
        this.reportSettingsRepository = reportSettingsRepository;
        this.mailer = mailer;
        this.mail = mail;
        this.aiProvider = aiProvider;
        this.policy = policy;
        this.objectMapper = objectMapper;
        this.tx = new TransactionTemplate(transactionManager);
    }

    /**
     * 한 번 돈다.
     *
     * @param trigger   SCHEDULE / MANUAL
     * @param forceMail true 면 실행한 것이 없어도 메일을 보낸다(정기 아침 보고·수동 요청)
     */
    public RunResult run(Long accountId, String trigger, boolean forceMail) {
        AccountScope scope = accountService.scope(accountId);
        LocalDateTime now = LocalDateTime.now();
        List<RunResult> history = recent(scope.id());
        List<RunResult> budgetHistory = budgetHistory(scope.id(), now);

        List<CampaignFacts> facts = factsService.collect(scope, now, previousRank1(history));
        List<BudgetAdvice> advice = new ArrayList<>();
        for (CampaignFacts f : facts) {
            LastChange last = lastBudgetChange(budgetHistory, f.nccCampaignId());
            advice.add(BudgetAdvisor.advise(f, now, last.at(), last.cut()));
        }
        Map<String, KeywordFact> pauseCandidates = pauseCandidates(facts);
        Map<String, List<QueryFact>> excludeCandidates = excludeCandidates(facts);

        String factsText = AgentTeamFactsText.render(facts, advice, pauseCandidates.values(), excludeCandidates);
        boolean aiAvailable = !(aiProvider instanceof StubAiProvider);
        List<TeamReport> reports = new ArrayList<>();
        reports.add(team("마케팅 기획팀", AgentTeamPrompts.PLANNING, factsText, aiAvailable, () -> fallbackPlanning(facts)));
        reports.add(team("마케팅팀", AgentTeamPrompts.MARKETING, factsText, aiAvailable, () -> fallbackMarketing(facts)));
        reports.add(team("자금관리팀", AgentTeamPrompts.FINANCE, factsText, aiAvailable, () -> fallbackFinance(advice)));

        Director director = direct(factsText, reports, aiAvailable, advice);
        boolean dry = policy.dryRun();
        List<ActionRecord> actions = new ArrayList<>();
        applyBudgets(scope, advice, director, dry, actions);
        applyPauses(scope, director, activeKeywords(facts), dry, actions);
        applyExcludes(scope, director, excludeCandidates, facts, dry, actions);
        applyMaxCpc(scope, director, facts, actions);
        applyNightOff(scope, director, facts, actions);
        applyAdds(scope, director, facts, dry, actions);
        ensureSearchOnly(scope, facts, dry, actions);

        List<String> alerts = watchdog(facts, now);
        List<String> todo = new ArrayList<>(alerts);
        todo.addAll(director.todo());
        facts.forEach(f -> f.dataNotes().forEach(n -> todo.add("[" + f.name() + "] " + n)));
        reports.add(new TeamReport("총괄기획자", director.summary(), List.of()));

        long applied = actions.stream().filter(a -> APPLIED.equals(a.status())).count();
        String summary = summarize(facts, actions);
        RunResult result = new RunResult(null, now, trigger, summary, facts, advice, reports, actions, todo,
                director.aiUsed(), false, null);

        boolean mailIt = forceMail || applied > 0 || !alerts.isEmpty();
        String mailNote = null;
        boolean mailed = false;
        if (mailIt) {
            List<String> to = reportSettingsRepository.findByAdAccountId(scope.id()).map(ReportSettings::recipientList)
                    .orElse(List.of());
            if (to.isEmpty()) {
                mailNote = "보고 메일 받는 사람이 설정되지 않아 보내지 않았습니다.";
            } else if (!mailer.configured()) {
                mailNote = "메일 서버가 설정되지 않아 보내지 않았습니다.";
            } else {
                try {
                    AgentTeamMail.Mail m = mail.build(scope.account().getName(), result);
                    mailer.send(to, m.subject(), m.html());
                    mailed = true;
                    mailNote = String.join(", ", to) + " 로 보냈습니다.";
                } catch (RuntimeException e) {
                    log.error("에이전트 팀 보고 메일 실패: {}", e.getMessage());
                    mailNote = "메일 발송 실패: " + e.getMessage();
                }
            }
        }
        RunResult saved = new RunResult(null, now, trigger, summary, facts, advice, reports, actions, todo,
                director.aiUsed(), mailed, mailNote);
        AgentTeamRun run = runRepository.save(new AgentTeamRun(scope.id(), now, trigger, summary, (int) applied, mailed,
                toJson(saved)));
        log.info("에이전트 팀 실행: 계정 {} {} (반영 {}건, 메일 {})", scope.id(), summary, applied, mailed);
        return withId(saved, run.getId());
    }

    public List<RunListItem> runs(Long accountId) {
        AccountScope scope = accountService.scope(accountId);
        return runRepository.findTop20ByAdAccountIdOrderByIdDesc(scope.id()).stream()
                .map(r -> new RunListItem(r.getId(), r.getRanAt(), r.getRunTrigger(), r.getSummary(),
                        r.getActionsApplied(), r.isMailed()))
                .toList();
    }

    public RunResult detail(Long accountId, Long runId) {
        AccountScope scope = accountService.scope(accountId);
        AgentTeamRun run = runRepository.findById(runId)
                .filter(r -> r.getAdAccountId().equals(scope.id()))
                .orElseThrow(() -> new com.marketingagent.common.exception.BadRequestException("기록을 찾을 수 없습니다."));
        return withId(fromJson(run.getContentJson()), run.getId());
    }

    // --- 사고 감시 ---

    static final int DEAD_DAYS = 3;
    static final long NO_LEAD_COST = 50_000;
    static final double DEAD_KEYWORD_SHARE = 0.7;

    /**
     * 사람이 보기 전에 먼저 잡아야 하는 사고. 결과가 있으면 실행할 때마다 메일을 보낸다.
     * ① 켜진 캠페인이 며칠째 노출 0 ② 돈은 나가는데 문의 0 ③ 켜진 키워드 대부분이 검색이 없어 노출 0.
     */
    static List<String> watchdog(List<CampaignFacts> facts, LocalDateTime now) {
        List<String> alerts = new ArrayList<>();
        for (CampaignFacts f : facts) {
            if (f.status() != null && !f.status().contains("ELIGIBLE")) {
                continue;
            }
            List<DayFact> days = f.days() == null ? List.of() : f.days().stream()
                    .filter(d -> d.date().isBefore(now.toLocalDate()))
                    .sorted(java.util.Comparator.comparing(DayFact::date).reversed())
                    .limit(DEAD_DAYS).toList();
            boolean deadDays = days.size() == DEAD_DAYS && days.stream().allMatch(d -> d.imp() == 0);
            boolean deadToday = now.getHour() >= 12 && f.today() != null && f.today().imp() == 0;
            if (deadDays || deadToday) {
                alerts.add("[긴급][" + f.name() + "] 캠페인이 켜져 있는데 노출이 0입니다"
                        + (deadDays ? "(최근 " + DEAD_DAYS + "일 연속)" : "(오늘 정오까지)")
                        + ". 키워드 검색량·입찰가·광고 검수·비즈채널을 바로 점검합니다.");
            }
            Totals t = f.last14();
            if (t != null && t.cost() >= NO_LEAD_COST && t.leads() == 0 && t.conversions() == 0) {
                alerts.add("[긴급][" + f.name() + "] 최근 14일 광고비 " + String.format("%,d", t.cost())
                        + "원, 클릭 " + t.clk() + "회인데 문의 0건입니다. 검색어 의도·랜딩 첫 화면(가격·전화·카톡)·문의 폼을 점검해야 합니다.");
            }
            List<KeywordFact> active = f.keywords() == null ? List.of()
                    : f.keywords().stream().filter(KeywordFact::active).toList();
            long dead = active.stream().filter(k -> k.imp() == 0).count();
            if (active.size() >= 10 && dead >= active.size() * DEAD_KEYWORD_SHARE) {
                alerts.add("[경고][" + f.name() + "] 켜진 키워드 " + active.size() + "개 중 " + dead
                        + "개가 14일 동안 노출 0입니다. 검색량이 없는 키워드라 돈을 써도 손님이 오지 않습니다. 검색량 있는 키워드로 옮겨야 합니다.");
            }
        }
        return alerts;
    }

    // --- 후보 ---

    /** 최근 14일 클릭 5회·광고비 3만 원 이상인데 문의·전환이 없는 활성 키워드. */
    static Map<String, KeywordFact> pauseCandidates(List<CampaignFacts> facts) {
        Map<String, KeywordFact> result = new LinkedHashMap<>();
        for (CampaignFacts f : facts) {
            f.keywords().stream()
                    .filter(KeywordFact::active)
                    .filter(k -> k.clk() >= PAUSE_MIN_CLICKS && k.cost() >= PAUSE_MIN_COST && k.leads() == 0 && k.conversions() == 0)
                    .limit(10)
                    .forEach(k -> result.put(k.nccKeywordId(), k));
        }
        return result;
    }

    /**
     * 최근 14일 광고비 3천 원 이상 쓴 검색어 중 켜진 등록 키워드가 아닌 것.
     * 꺼 둔 키워드와 같은 검색어도 다른 키워드에 확장으로 걸려 돈이 나가므로 후보에 넣는다.
     */
    static Map<String, List<QueryFact>> excludeCandidates(List<CampaignFacts> facts) {
        Map<String, List<QueryFact>> result = new LinkedHashMap<>();
        for (CampaignFacts f : facts) {
            Set<String> registered = f.keywords().stream().filter(KeywordFact::active)
                    .map(k -> CampaignFactsService.norm(k.keyword()))
                    .collect(Collectors.toSet());
            List<QueryFact> list = f.queries().stream()
                    .filter(q -> q.cost() >= EXCLUDE_MIN_COST && !registered.contains(CampaignFactsService.norm(q.query())))
                    .toList();
            if (!list.isEmpty()) {
                result.put(f.nccCampaignId(), list);
            }
        }
        return result;
    }

    // --- 팀 보고 ---

    private TeamReport team(String name, String system, String factsText, boolean aiAvailable,
            java.util.function.Supplier<TeamReport> fallback) {
        if (!aiAvailable) {
            return fallback.get();
        }
        try {
            JsonNode node = json(aiProvider.generate(new AiRequest(system, "[자료]\n" + factsText, null)).content());
            List<String> points = new ArrayList<>();
            node.path("points").forEach(p -> points.add(p.asText()));
            return new TeamReport(name, node.path("summary").asText(""), points);
        } catch (RuntimeException e) {
            log.warn("{} AI 보고 실패: {}", name, e.getMessage());
            TeamReport fb = fallback.get();
            return new TeamReport(name, fb.summary() + " (AI 응답 실패로 규칙 보고로 대신함)", fb.points());
        }
    }

    record Director(String summary, Map<String, Boolean> budget, Map<String, String> budgetReason,
            Map<String, String> pause, Map<String, Map<String, String>> exclude, List<String> todo, boolean aiUsed,
            Map<String, Long> maxCpc, Map<String, Boolean> nightOff, Map<String, String> otherReason, List<NewKeywordPlan> adds) {}

    record NewKeywordPlan(String campaignId, String adgroupId, String keyword, String reason) {}

    private Director direct(String factsText, List<TeamReport> reports, boolean aiAvailable, List<BudgetAdvice> advice) {
        if (aiAvailable) {
            try {
                StringBuilder user = new StringBuilder("[자료]\n").append(factsText).append("\n[팀 보고]\n");
                for (TeamReport r : reports) {
                    user.append("## ").append(r.team()).append('\n').append(r.summary()).append('\n');
                    r.points().forEach(p -> user.append("- ").append(p).append('\n'));
                }
                JsonNode node = json(askDirector(user.toString()));
                Map<String, Boolean> budget = new HashMap<>();
                Map<String, String> budgetReason = new HashMap<>();
                node.path("budget").forEach(b -> {
                    budget.put(b.path("campaignId").asText(), b.path("apply").asBoolean(false));
                    budgetReason.put(b.path("campaignId").asText(), b.path("reason").asText(""));
                });
                Map<String, String> pause = new LinkedHashMap<>();
                node.path("pause").forEach(p -> pause.put(p.path("keywordId").asText(), p.path("reason").asText("")));
                Map<String, Map<String, String>> exclude = new LinkedHashMap<>();
                node.path("exclude").forEach(x -> exclude.computeIfAbsent(x.path("campaignId").asText(), k -> new LinkedHashMap<>())
                        .put(x.path("query").asText(), x.path("reason").asText("")));
                List<String> todo = new ArrayList<>();
                node.path("todo").forEach(t -> todo.add(t.asText()));
                Map<String, Long> maxCpc = new LinkedHashMap<>();
                Map<String, Boolean> nightOff = new LinkedHashMap<>();
                Map<String, String> otherReason = new HashMap<>();
                node.path("maxCpc").forEach(m -> {
                    maxCpc.put(m.path("campaignId").asText(), m.path("value").asLong(0));
                    otherReason.put("maxCpc:" + m.path("campaignId").asText(), m.path("reason").asText(""));
                });
                node.path("nightOff").forEach(m -> {
                    nightOff.put(m.path("campaignId").asText(), m.path("on").asBoolean(false));
                    otherReason.put("night:" + m.path("campaignId").asText(), m.path("reason").asText(""));
                });
                List<NewKeywordPlan> adds = new ArrayList<>();
                node.path("addKeywords").forEach(a -> adds.add(new NewKeywordPlan(a.path("campaignId").asText(),
                        a.path("adgroupId").asText(), a.path("keyword").asText().trim(), a.path("reason").asText(""))));
                return new Director(node.path("summary").asText(""), budget, budgetReason, pause, exclude, todo, true,
                        maxCpc, nightOff, otherReason, adds);
            } catch (RuntimeException e) {
                log.warn("총괄기획자 AI 판단 실패: {}", e.getMessage());
            }
        }
        // AI 없이: 예산 규칙만 적용한다. 키워드 중지·제외는 사람 판단이 필요해 하지 않는다.
        Map<String, Boolean> budget = new HashMap<>();
        advice.forEach(a -> budget.put(a.nccCampaignId(), a.changes()));
        String summary = advice.stream().map(a -> a.campaign() + ": " + a.verdict() + " — " + a.reason())
                .collect(Collectors.joining(" "));
        return new Director("AI 판단을 쓸 수 없어 예산 규칙만 적용했습니다. " + summary, budget, Map.of(), Map.of(), Map.of(),
                List.of(), false, Map.of(), Map.of(), Map.of(), List.of());
    }

    /**
     * 총괄기획자 판단. 지정한 모델(예: Fable)이 실패하거나 거절하면 기본 모델(Opus)로 한 번 더 판단한다.
     */
    private String askDirector(String user) {
        String model = properties.directorModel();
        if (model != null) {
            try {
                String raw = aiProvider.generate(new AiRequest(AgentTeamPrompts.DIRECTOR, user, model)).content();
                json(raw);
                return raw;
            } catch (RuntimeException e) {
                log.warn("총괄기획자 {} 판단 실패, 기본 모델로 다시 판단합니다: {}", model, e.getMessage());
            }
        }
        return aiProvider.generate(new AiRequest(AgentTeamPrompts.DIRECTOR, user, null)).content();
    }

    // --- 실행 ---

    private void applyBudgets(AccountScope scope, List<BudgetAdvice> advice, Director director, boolean dry,
            List<ActionRecord> actions) {
        for (BudgetAdvice a : advice) {
            if (!a.changes()) {
                continue;
            }
            String reason = a.reason() + (director.budgetReason().containsKey(a.nccCampaignId())
                    && !director.budgetReason().get(a.nccCampaignId()).isBlank()
                    ? " / 총괄: " + director.budgetReason().get(a.nccCampaignId()) : "");
            if (!Boolean.TRUE.equals(director.budget().get(a.nccCampaignId()))) {
                actions.add(new ActionRecord(TYPE_BUDGET, a.campaign(), a.campaign(), won(a.currentDailyBudget()),
                        won(a.recommendedDailyBudget()), reason, "보류"));
                continue;
            }
            String status = DRY;
            if (!dry) {
                try {
                    long appliedBudget = scope.client().updateCampaignDailyBudget(a.nccCampaignId(), a.recommendedDailyBudget());
                    tx.executeWithoutResult(s -> campaignRepository.findByAdAccountIdAndNccCampaignId(scope.id(), a.nccCampaignId())
                            .ifPresent(c -> c.update(c.getName(), c.getCampaignTp(), c.getStatus(), appliedBudget)));
                    status = APPLIED;
                } catch (RuntimeException e) {
                    log.error("에이전트 팀 일예산 변경 실패: {}", a.campaign(), e);
                    status = FAILED;
                }
            }
            actions.add(new ActionRecord(TYPE_BUDGET, a.campaign(), a.campaign(), won(a.currentDailyBudget()),
                    won(a.recommendedDailyBudget()), reason, status));
        }
    }

    private void applyPauses(AccountScope scope, Director director, Map<String, KeywordFact> candidates, boolean dry,
            List<ActionRecord> actions) {
        int done = 0;
        for (Map.Entry<String, String> e : director.pause().entrySet()) {
            KeywordFact k = candidates.get(e.getKey());
            if (k == null || done >= MAX_PAUSES) {
                continue;
            }
            done++;
            String status = DRY;
            if (!dry) {
                try {
                    scope.client().setKeywordPaused(k.nccKeywordId(), k.nccAdgroupId(), true);
                    tx.executeWithoutResult(s -> keywordRepository.findByAdAccountIdAndNccKeywordId(scope.id(), k.nccKeywordId())
                            .ifPresent(found -> found.update(found.getKeyword(), "PAUSED", found.getBidAmt(), found.getUseGroupBidAmt())));
                    status = APPLIED;
                } catch (RuntimeException ex) {
                    log.error("에이전트 팀 키워드 중지 실패: {}", k.keyword(), ex);
                    status = FAILED;
                }
            }
            actions.add(new ActionRecord(TYPE_PAUSE, k.adgroup(), k.keyword(), "켜짐", "꺼짐",
                    String.format("최근 14일 클릭 %d회·광고비 %,d원, 문의 %d건. %s", k.clk(), k.cost(), k.leads(), e.getValue()), status));
        }
    }

    private void applyExcludes(AccountScope scope, Director director, Map<String, List<QueryFact>> candidates,
            List<CampaignFacts> facts, boolean dry, List<ActionRecord> actions) {
        int done = 0;
        for (Map.Entry<String, Map<String, String>> byCampaign : director.exclude().entrySet()) {
            String cid = byCampaign.getKey();
            Map<String, QueryFact> allowed = candidates.getOrDefault(cid, List.of()).stream()
                    .collect(Collectors.toMap(q -> CampaignFactsService.norm(q.query()), q -> q, (a, b) -> a));
            String campaignName = facts.stream().filter(f -> f.nccCampaignId().equals(cid)).map(CampaignFacts::name)
                    .findFirst().orElse(cid);
            List<AdGroup> groups = adgroupRepository.findByAdAccountIdAndNccCampaignIdOrderByNameAsc(scope.id(), cid).stream()
                    .filter(g -> g.getStatus() == null || !g.getStatus().contains("DELETED"))
                    .toList();
            for (Map.Entry<String, String> x : byCampaign.getValue().entrySet()) {
                QueryFact q = allowed.get(CampaignFactsService.norm(x.getKey()));
                if (q == null || done >= MAX_EXCLUDES || groups.isEmpty()) {
                    continue;
                }
                done++;
                String status = DRY;
                if (!dry) {
                    int ok = 0;
                    for (AdGroup g : groups) {
                        try {
                            scope.client().addRestrictedKeywords(g.getNccAdgroupId(), List.of(q.query()), "KEYWORD_PLUS_RESTRICT");
                            ok++;
                        } catch (RuntimeException ex) {
                            log.warn("제외 키워드 등록 실패: {} / {} {}", g.getName(), q.query(), ex.getMessage());
                        }
                    }
                    status = ok > 0 ? APPLIED : FAILED;
                }
                actions.add(new ActionRecord(TYPE_EXCLUDE, campaignName, q.query(), "-", "제외(광고그룹 " + groups.size() + "개)",
                        String.format("최근 14일 클릭 %d회·광고비 %,d원. %s", q.clk(), q.cost(), x.getValue()), status));
            }
        }
    }

    /** 총괄이 끌 수 있는 키워드: 맡은 캠페인의 켜진 키워드 전부. */
    static Map<String, KeywordFact> activeKeywords(List<CampaignFacts> facts) {
        Map<String, KeywordFact> map = new LinkedHashMap<>();
        facts.forEach(f -> f.keywords().stream().filter(KeywordFact::active).forEach(k -> map.put(k.nccKeywordId(), k)));
        return map;
    }

    /** 클릭 1회 최대 금액. 실시간 입찰이 다음 시각부터 이 상한 안에서 목표 순위를 따라간다. */
    private void applyMaxCpc(AccountScope scope, Director director, List<CampaignFacts> facts, List<ActionRecord> actions) {
        for (Map.Entry<String, Long> e : director.maxCpc().entrySet()) {
            CampaignFacts f = facts.stream().filter(x -> x.nccCampaignId().equals(e.getKey())).findFirst().orElse(null);
            if (f == null || e.getValue() == null || e.getValue() <= 0) {
                continue;
            }
            long clamped = clampMaxCpc(f.maxCpc(), e.getValue(), f.targetCpa());
            long next = properties.maxCpcCap() > 0 ? Math.min(clamped, properties.maxCpcCap()) : clamped;
            if (next == f.maxCpc()) {
                continue;
            }
            tx.executeWithoutResult(s -> campaignRepository.findByAdAccountIdAndNccCampaignId(scope.id(), f.nccCampaignId())
                    .ifPresent(c -> c.changeMaxCpc(next)));
            String reason = director.otherReason().getOrDefault("maxCpc:" + f.nccCampaignId(), "");
            if (next != e.getValue()) {
                reason += String.format(" (요청 %,d원은 한도 밖이라 %,d원으로 맞춤)", e.getValue(), next);
            }
            actions.add(new ActionRecord(TYPE_MAX_CPC, f.name(), "클릭 1회 최대 금액", won(f.maxCpc()), won(next), reason, APPLIED));
        }
    }

    /** 한 번에 현재의 0.5~2배, 300원 ~ min(2만 원, 목표 전환당 비용의 1/5). 현재 값이 없으면 5천 원까지. */
    static long clampMaxCpc(long current, long wanted, long targetCpa) {
        long upper = Math.min(MAX_MAX_CPC, Math.max(MIN_MAX_CPC, targetCpa / 5));
        long lo = current > 0 ? Math.max(MIN_MAX_CPC, current / 2) : MIN_MAX_CPC;
        long hi = current > 0 ? Math.min(upper, current * 2) : Math.min(upper, 5_000);
        long v = Math.max(lo, Math.min(hi, wanted));
        return v / 10 * 10;
    }

    private void applyNightOff(AccountScope scope, Director director, List<CampaignFacts> facts, List<ActionRecord> actions) {
        for (Map.Entry<String, Boolean> e : director.nightOff().entrySet()) {
            CampaignFacts f = facts.stream().filter(x -> x.nccCampaignId().equals(e.getKey())).findFirst().orElse(null);
            if (f == null || e.getValue() == null || f.nightOff() == e.getValue()) {
                continue;
            }
            boolean on = e.getValue();
            tx.executeWithoutResult(s -> campaignRepository.findByAdAccountIdAndNccCampaignId(scope.id(), f.nccCampaignId())
                    .ifPresent(c -> c.changeNightOff(on)));
            actions.add(new ActionRecord(TYPE_NIGHT, f.name(), "새벽 0~7시", on ? "노출" : "차단", on ? "차단" : "노출",
                    director.otherReason().getOrDefault("night:" + f.nccCampaignId(), ""), APPLIED));
        }
    }

    private void applyAdds(AccountScope scope, Director director, List<CampaignFacts> facts, boolean dry,
            List<ActionRecord> actions) {
        Set<String> registered = keywordRepository.findByAdAccountId(scope.id()).stream()
                .map(k -> CampaignFactsService.norm(k.getKeyword())).collect(Collectors.toCollection(HashSet::new));
        int done = 0;
        for (NewKeywordPlan plan : director.adds()) {
            if (done >= MAX_ADDS) {
                break;
            }
            CampaignFacts f = facts.stream().filter(x -> x.nccCampaignId().equals(plan.campaignId())).findFirst().orElse(null);
            String kw = plan.keyword() == null ? "" : plan.keyword().replace(" ", "");
            if (f == null || kw.length() < 2 || kw.length() > 25 || registered.contains(CampaignFactsService.norm(kw))
                    || forbidden(f, kw)) {
                continue;
            }
            AgentTeamDtos.AdgroupFact group = f.adgroups().stream().filter(g -> g.nccAdgroupId().equals(plan.adgroupId()))
                    .findFirst().orElse(null);
            if (group == null) {
                continue;
            }
            long cap = f.maxCpc() > 0 ? f.maxCpc() : 1_000;
            Long estimate = rankEstimate(scope, kw);
            if (estimate != null && estimate > cap) {
                registered.add(CampaignFactsService.norm(kw));
                actions.add(new ActionRecord(TYPE_ADD, f.name(), kw, "-", "추가 안 함",
                        String.format("모바일 %d위 예상 입찰가 %,d원이 클릭 1회 상한 %,d원보다 비쌉니다. 싼 키워드만 운영합니다.",
                                TARGET_RANK, estimate, cap), SKIPPED));
                continue;
            }
            long bid = estimate != null ? positionBid(estimate, cap) : startBid(f.maxCpc());
            done++;
            registered.add(CampaignFactsService.norm(kw));
            String status = DRY;
            if (!dry) {
                try {
                    var created = scope.client().createKeywords(group.nccAdgroupId(),
                            List.of(new com.marketingagent.integration.naver.SearchAdClient.NewKeyword(kw, bid)));
                    tx.executeWithoutResult(s -> created.forEach(k -> keywordRepository.save(new com.marketingagent.domain.ads.AdKeyword(
                            scope.id(), k.nccKeywordId(), k.nccAdgroupId(), k.keyword(), k.status(), k.bidAmt(), k.useGroupBidAmt()))));
                    status = created.isEmpty() ? FAILED : APPLIED;
                } catch (RuntimeException ex) {
                    log.warn("키워드 추가 실패: {} {}", kw, ex.getMessage());
                    status = FAILED;
                }
            }
            actions.add(new ActionRecord(TYPE_ADD, f.name(), kw, "-", group.name() + " (시작 입찰 " + won(bid) + ")",
                    plan.reason(), status));
        }
    }

    /** 모바일 목표 순위 추정 입찰가. 받지 못하면 null. */
    private Long rankEstimate(AccountScope scope, String keyword) {
        try {
            Long value = scope.client().estimateBidForPosition(List.of(keyword), TARGET_RANK, "MOBILE").get(keyword);
            return value != null && value > 0 ? value : null;
        } catch (RuntimeException e) {
            log.warn("순위 추정 입찰가 조회 실패: {} {}", keyword, e.getMessage());
            return null;
        }
    }

    /** 목표 순위 추정가보다 10% 높게(순위 유지 여유), 70원~상한, 10원 단위 올림. */
    static long positionBid(long estimate, long cap) {
        long up = (long) Math.ceil(estimate * 1.1 / 10.0) * 10;
        return Math.max(70, Math.min(cap, up));
    }

    /** 새 키워드 시작 입찰가: 입찰 상한의 절반(70원~상한). 이후 실시간 입찰이 목표 순위에 맞춘다. */
    static long startBid(long maxCpc) {
        long cap = maxCpc > 0 ? maxCpc : 1_000;
        return Math.max(70, cap / 2 / 10 * 10);
    }

    /** 업체 설명에 '중고'를 다루지 않는다고 적혀 있으면 중고 키워드는 넣지 않는다. */
    static boolean forbidden(CampaignFacts f, String keyword) {
        String note = f.businessNote() == null ? "" : f.businessNote();
        return keyword.contains("중고") && !note.contains("중고차 판매");
    }

    /** 맡은 캠페인의 광고그룹 노출 매체를 '검색 매체만'으로 유지한다(콘텐츠 매체로 돈이 새는 것을 막음). */
    private void ensureSearchOnly(AccountScope scope, List<CampaignFacts> facts, boolean dry, List<ActionRecord> actions) {
        if (dry) {
            return;
        }
        for (CampaignFacts f : facts) {
            for (AgentTeamDtos.AdgroupFact g : f.adgroups()) {
                try {
                    if (scope.client().ensureSearchOnlyMedia(g.nccAdgroupId())) {
                        actions.add(new ActionRecord(TYPE_MEDIA, f.name(), g.name(), "전체 매체", "검색 매체만",
                                "콘텐츠 매체 노출은 검색 의도가 없어 클릭만 나고 문의로 이어지지 않으므로 검색 매체로만 노출합니다.", APPLIED));
                    }
                } catch (RuntimeException ex) {
                    log.warn("노출 매체 변경 실패: {} {}", g.name(), ex.getMessage());
                }
            }
        }
    }

    // --- 규칙 보고(AI 를 못 쓸 때) ---

    private static TeamReport fallbackPlanning(List<CampaignFacts> facts) {
        List<String> points = new ArrayList<>();
        for (CampaignFacts f : facts) {
            f.keywords().stream().filter(k -> k.cost() > 0).limit(3).forEach(k -> points.add(String.format(
                    "[%s] %s: 14일 클릭 %d회, 광고비 %,d원, 문의 %d건", f.name(), k.keyword(), k.clk(), k.cost(), k.leads())));
        }
        return new TeamReport("마케팅 기획팀", "광고비 상위 키워드입니다(규칙 보고).", points);
    }

    private static TeamReport fallbackMarketing(List<CampaignFacts> facts) {
        List<String> points = new ArrayList<>();
        for (CampaignFacts f : facts) {
            points.add(String.format("[%s] 새벽(0~6시) 광고비 비중 %.1f%%, 모바일 %.1f%%", f.name(), f.hours().night(), f.hours().mobile()));
            for (CompetitorFact c : f.competitors()) {
                if (c.previousRank1Bid() > 0 && c.rank1Bid() != c.previousRank1Bid()) {
                    points.add(String.format("[경쟁사] %s 1위 추정 입찰가 %,d원 → %,d원", c.keyword(), c.previousRank1Bid(), c.rank1Bid()));
                }
            }
        }
        return new TeamReport("마케팅팀", "시간대·경쟁 지표입니다(규칙 보고).", points);
    }

    private static TeamReport fallbackFinance(List<BudgetAdvice> advice) {
        return new TeamReport("자금관리팀", "예산 규칙 판단입니다(규칙 보고).",
                advice.stream().map(a -> a.campaign() + " " + a.verdict() + ": " + a.reason()).toList());
    }

    // --- 기록 ---

    private List<RunResult> recent(Long accountId) {
        return parse(runRepository.findTop20ByAdAccountIdOrderByIdDesc(accountId));
    }

    private List<RunResult> parse(List<AgentTeamRun> runs) {
        List<RunResult> list = new ArrayList<>();
        for (AgentTeamRun r : runs) {
            try {
                list.add(fromJson(r.getContentJson()));
            } catch (RuntimeException e) {
                log.warn("에이전트 팀 기록을 읽지 못했습니다: {}", r.getId());
            }
        }
        return list;
    }

    private static Map<String, Long> previousRank1(List<RunResult> history) {
        Map<String, Long> map = new HashMap<>();
        if (!history.isEmpty()) {
            history.get(0).campaigns().forEach(f -> f.competitors().forEach(c -> {
                if (c.rank1Bid() > 0) {
                    map.put(c.keyword(), c.rank1Bid());
                }
            }));
        }
        return map;
    }

    /** 예산 대기 기간을 판단할 기록. 하루 여러 번 돌면 최근 20회가 3일도 안 되므로 횟수가 아니라 날짜로 읽는다. */
    private List<RunResult> budgetHistory(Long accountId, LocalDateTime now) {
        return parse(runRepository.findByAdAccountIdAndRanAtGreaterThanEqualOrderByIdDesc(accountId,
                now.minusDays(BudgetAdvisor.RAISE_COOLDOWN_DAYS + 1)));
    }

    LastChange lastBudgetChange(Long accountId, String nccCampaignId, LocalDateTime now) {
        return lastBudgetChange(budgetHistory(accountId, now), nccCampaignId);
    }

    record LastChange(LocalDateTime at, boolean cut) {}

    static LastChange lastBudgetChange(List<RunResult> history, String nccCampaignId) {
        for (RunResult r : history) {
            for (BudgetAdvice a : r.budget()) {
                if (!a.nccCampaignId().equals(nccCampaignId) || !a.changes()) {
                    continue;
                }
                boolean applied = r.actions().stream().anyMatch(x -> TYPE_BUDGET.equals(x.type())
                        && a.campaign().equals(x.campaign()) && (APPLIED.equals(x.status()) || DRY.equals(x.status())));
                if (applied) {
                    return new LastChange(r.ranAt(), a.recommendedDailyBudget() < a.currentDailyBudget());
                }
            }
        }
        return new LastChange(null, false);
    }

    static String summarize(List<CampaignFacts> facts, List<ActionRecord> actions) {
        long cost = facts.stream().mapToLong(f -> f.last7().cost()).sum();
        long results = facts.stream().mapToLong(f -> f.last7().results()).sum();
        long applied = actions.stream().filter(a -> APPLIED.equals(a.status()) || DRY.equals(a.status())).count();
        Set<String> types = new HashSet<>();
        actions.stream().filter(a -> APPLIED.equals(a.status()) || DRY.equals(a.status())).forEach(a -> types.add(a.type()));
        return String.format("최근 7일 광고비 %,d원 · 문의/전환 %d건 · 실행 %d건%s", cost, results, applied,
                types.isEmpty() ? "" : "(" + String.join(", ", types) + ")");
    }

    private JsonNode json(String raw) {
        int start = raw.indexOf('{');
        int end = raw.lastIndexOf('}');
        if (start < 0 || end <= start) {
            throw new IllegalStateException("JSON 응답이 아닙니다");
        }
        try {
            return objectMapper.readTree(raw.substring(start, end + 1));
        } catch (Exception e) {
            throw new IllegalStateException("JSON 을 읽지 못했습니다: " + e.getMessage());
        }
    }

    private String toJson(RunResult result) {
        try {
            return objectMapper.writeValueAsString(result);
        } catch (Exception e) {
            throw new IllegalStateException("에이전트 팀 기록을 저장하지 못했습니다", e);
        }
    }

    private RunResult fromJson(String json) {
        try {
            return objectMapper.readValue(json, RunResult.class);
        } catch (Exception e) {
            throw new IllegalStateException("에이전트 팀 기록을 읽지 못했습니다", e);
        }
    }

    private static RunResult withId(RunResult r, Long id) {
        return new RunResult(id, r.ranAt(), r.trigger(), r.summary(), r.campaigns(), r.budget(), r.reports(), r.actions(),
                r.todo(), r.aiUsed(), r.mailed(), r.mailNote());
    }

    static String won(long v) {
        return String.format("%,d원", v);
    }

}
