package com.marketingagent.domain.ads.agentteam;

import com.marketingagent.domain.ads.AdCampaign;
import com.marketingagent.domain.ads.AdCampaignRepository;
import com.marketingagent.domain.ads.AdGroup;
import com.marketingagent.domain.ads.AdGroupRepository;
import com.marketingagent.domain.ads.AdKeyword;
import com.marketingagent.domain.ads.AdKeywordRepository;
import com.marketingagent.domain.ads.KeywordStatDailyRepository;
import com.marketingagent.domain.ads.KeywordStatHourlyRepository;
import com.marketingagent.domain.ads.SearchQueryDailyRepository;
import com.marketingagent.domain.ads.account.AccountScope;
import com.marketingagent.domain.ads.autopilot.AutopilotGoals;
import com.marketingagent.domain.ads.autopilot.AutopilotSettingsRepository;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.AdgroupFact;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.CampaignFacts;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.CompetitorFact;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.DayFact;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.HourShare;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.KeywordFact;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.QueryFact;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.Totals;
import com.marketingagent.domain.ads.dto.DailyPoint;
import com.marketingagent.domain.ads.dto.KeywordAggregate;
import com.marketingagent.domain.ads.dto.KeywordHourAggregate;
import com.marketingagent.domain.ads.dto.SearchQueryAggregate;
import com.marketingagent.integration.naver.dto.RelatedKeyword;
import com.marketingagent.integration.naver.dto.StatRow;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * 에이전트 팀이 판단할 근거 수치를 캠페인(사업)별로 모은다. 한 광고 계정 안에 여러 사업(캠페인)이 있을 수 있어
 * 계정이 아니라 캠페인 단위로 계산한다. 네이버 조회가 실패해도 DB 에 쌓인 값으로 계속하고, 빠진 것은 dataNotes 에 적는다.
 */
@Slf4j
@Service
public class CampaignFactsService {

    static final int COMPETITOR_KEYWORDS = 5;
    static final int TOP_QUERIES = 30;

    private final AdCampaignRepository campaignRepository;
    private final AdGroupRepository adgroupRepository;
    private final AdKeywordRepository keywordRepository;
    private final KeywordStatDailyRepository dailyRepository;
    private final KeywordStatHourlyRepository hourlyRepository;
    private final SearchQueryDailyRepository queryRepository;
    private final LeadRepository leadRepository;
    private final AutopilotGoals goals;
    private final AutopilotSettingsRepository settingsRepository;
    private final long defaultTargetCpa;

    public CampaignFactsService(AdCampaignRepository campaignRepository, AdGroupRepository adgroupRepository,
            AdKeywordRepository keywordRepository, KeywordStatDailyRepository dailyRepository,
            KeywordStatHourlyRepository hourlyRepository, SearchQueryDailyRepository queryRepository,
            LeadRepository leadRepository, AutopilotGoals goals, AutopilotSettingsRepository settingsRepository,
            @Value("${app.agent-team.default-target-cpa:100000}") long defaultTargetCpa) {
        this.goals = goals;
        this.settingsRepository = settingsRepository;
        this.campaignRepository = campaignRepository;
        this.adgroupRepository = adgroupRepository;
        this.keywordRepository = keywordRepository;
        this.dailyRepository = dailyRepository;
        this.hourlyRepository = hourlyRepository;
        this.queryRepository = queryRepository;
        this.leadRepository = leadRepository;
        this.defaultTargetCpa = defaultTargetCpa;
    }

    /**
     * @param previousRank1 지난 실행 때 키워드별 1위 추정 입찰가(경쟁 동향 비교용)
     */
    public List<CampaignFacts> collect(AccountScope scope, LocalDateTime now, Map<String, Long> previousRank1) {
        Long accountId = scope.id();
        LocalDate today = now.toLocalDate();
        LocalDate yesterday = today.minusDays(1);
        LocalDate since30 = today.minusDays(30);
        LocalDate monthStart = today.withDayOfMonth(1);
        LocalDate since = since30.isBefore(monthStart) ? since30 : monthStart;

        List<AdCampaign> campaigns = campaignRepository.findByAdAccountIdOrderByNameAsc(accountId).stream()
                .filter(c -> c.getStatus() == null || !c.getStatus().contains("DELETED"))
                .toList();
        Map<String, AdGroup> adgroups = adgroupRepository.findByAdAccountIdOrderByNameAsc(accountId).stream()
                .collect(Collectors.toMap(AdGroup::getNccAdgroupId, Function.identity(), (a, b) -> a));
        List<AdKeyword> keywords = keywordRepository.findByAdAccountId(accountId);
        Map<String, KeywordAggregate> stats14 = dailyRepository.aggregateByKeyword(accountId, today.minusDays(14), yesterday)
                .stream().collect(Collectors.toMap(KeywordAggregate::nccKeywordId, Function.identity(), (a, b) -> a));
        List<KeywordHourAggregate> hourly = hourlyRepository.aggregateByKeywordAndHour(accountId, today.minusDays(7), yesterday);
        List<Lead> leads = leadRepository.findByAdAccountIdAndReceivedAtGreaterThanEqualOrderByReceivedAtDesc(accountId,
                since.atStartOfDay());

        AutopilotGoals.Ceiling ceiling = goals.ceiling(accountId, settingsRepository.findByAdAccountId(accountId).orElse(null));
        List<String> accountNotes = new ArrayList<>();
        Map<String, StatRow> todayStats = new HashMap<>();
        try {
            List<String> ids = campaigns.stream().map(AdCampaign::getNccCampaignId).toList();
            if (!ids.isEmpty()) {
                scope.client().dailyStats(ids, today, today).forEach(r -> todayStats.put(r.id(), r));
            }
        } catch (RuntimeException e) {
            log.warn("오늘 실적 조회 실패: 계정 {} {}", accountId, e.getMessage());
            accountNotes.add("오늘 실적을 네이버에서 받아오지 못해 오늘 칸은 0으로 표시했습니다.");
        }

        List<CampaignFacts> result = new ArrayList<>();
        for (AdCampaign c : campaigns) {
            String cid = c.getNccCampaignId();
            List<String> notes = new ArrayList<>(accountNotes);
            // 직접 방문·일반 검색으로 온 문의는 광고비 성과가 아니므로 뺀다(누적 문의 수에는 남는다)
            List<Lead> cLeads = leads.stream().filter(l -> cid.equals(l.getNccCampaignId())).filter(Lead::fromAd).toList();

            List<DailyPoint> points = dailyRepository.aggregateByDateForCampaign(accountId, cid, since, yesterday);
            Map<LocalDate, Long> leadsByDay = cLeads.stream().collect(Collectors.groupingBy(
                    l -> l.getReceivedAt().toLocalDate(), Collectors.counting()));
            StatRow tr = todayStats.get(cid);
            Totals todayTotals = new Totals(tr != null ? tr.impCnt() : 0, tr != null ? tr.clkCnt() : 0,
                    tr != null ? tr.salesAmt() : 0, leadsByDay.getOrDefault(today, 0L), tr != null ? tr.ccnt() : 0);

            List<DayFact> days = new ArrayList<>();
            for (LocalDate d = today.minusDays(14); !d.isAfter(yesterday); d = d.plusDays(1)) {
                LocalDate day = d;
                DailyPoint p = points.stream().filter(x -> day.equals(x.statDate())).findFirst().orElse(null);
                days.add(new DayFact(day, p != null ? n(p.impCnt()) : 0, p != null ? n(p.clkCnt()) : 0,
                        p != null ? n(p.salesAmt()) : 0, leadsByDay.getOrDefault(day, 0L)));
            }

            Map<String, AdGroup> cGroups = adgroups.values().stream().filter(g -> cid.equals(g.getNccCampaignId()))
                    .collect(Collectors.toMap(AdGroup::getNccAdgroupId, Function.identity()));
            List<KeywordFact> kws = new ArrayList<>();
            for (AdKeyword k : keywords) {
                AdGroup g = cGroups.get(k.getNccAdgroupId());
                if (g == null) {
                    continue;
                }
                KeywordAggregate s = stats14.get(k.getNccKeywordId());
                long imp = s != null ? n(s.impCnt()) : 0;
                double rank = s != null && imp > 0 && s.rnkWeighted() != null ? s.rnkWeighted() / imp : 0;
                long kLeads = cLeads.stream().filter(l -> l.getReceivedAt().toLocalDate().isAfter(today.minusDays(15)))
                        .filter(l -> k.getNccKeywordId().equals(l.getNccKeywordId())
                                || (l.getNccKeywordId() == null && same(k.getKeyword(), l.getKeyword())))
                        .count();
                long bid = Boolean.TRUE.equals(k.getUseGroupBidAmt()) || k.getBidAmt() == null
                        ? n(g.getBidAmt()) : k.getBidAmt();
                kws.add(new KeywordFact(k.getNccKeywordId(), k.getNccAdgroupId(), k.getKeyword(), g.getName(), k.getStatus(),
                        bid, imp, s != null ? n(s.clkCnt()) : 0, s != null ? n(s.salesAmt()) : 0,
                        Math.round(rank * 10) / 10.0, kLeads, s != null ? n(s.ccnt()) : 0));
            }
            kws.sort(Comparator.comparingLong(KeywordFact::cost).reversed()
                    .thenComparing(Comparator.comparingLong(KeywordFact::imp).reversed()));

            List<QueryFact> queries = queryRepository.aggregateForCampaign(accountId, cid, today.minusDays(14), yesterday)
                    .stream().limit(TOP_QUERIES)
                    .map((SearchQueryAggregate q) -> new QueryFact(q.searchQuery(), n(q.impCnt()), n(q.clkCnt()), n(q.salesAmt())))
                    .toList();

            HourShare hours = hourShare(hourly.stream().filter(h -> cid.equals(h.nccCampaignId())).toList());

            long target = c.getTargetCpa() != null && c.getTargetCpa() > 0 ? c.getTargetCpa()
                    : c.getBreakEvenCpa() != null && c.getBreakEvenCpa() > 0 ? c.getBreakEvenCpa()
                    : scope.account().getTargetCpa() != null && scope.account().getTargetCpa() > 0 ? scope.account().getTargetCpa()
                    : defaultTargetCpa;
            String targetSource = c.getTargetCpa() != null && c.getTargetCpa() > 0 ? "캠페인 목표"
                    : c.getBreakEvenCpa() != null && c.getBreakEvenCpa() > 0 ? "캠페인 손익분기"
                    : scope.account().getTargetCpa() != null && scope.account().getTargetCpa() > 0 ? "계정 목표" : "기본값(설정 전)";

            List<AdgroupFact> groupFacts = cGroups.values().stream()
                    .filter(g -> g.getStatus() == null || !g.getStatus().contains("DELETED"))
                    .sorted(Comparator.comparing(AdGroup::getName))
                    .map(g -> new AdgroupFact(g.getNccAdgroupId(), g.getName(), g.getStatus(), n(g.getBidAmt()),
                            (int) kws.stream().filter(k -> g.getNccAdgroupId().equals(k.nccAdgroupId())).count(),
                            (int) kws.stream().filter(k -> g.getNccAdgroupId().equals(k.nccAdgroupId()) && k.active()).count()))
                    .toList();
            long effectiveMaxCpc = c.getMaxCpc() != null && c.getMaxCpc() > 0 ? c.getMaxCpc()
                    : groupFacts.isEmpty() ? ceiling.base() : ceiling.of(groupFacts.get(0).nccAdgroupId());
            String maxCpcSource = c.getMaxCpc() != null && c.getMaxCpc() > 0 ? "캠페인 설정" : "손익분기·계정 기본값 계산";

            Lead first = leadRepository.findFirstByAdAccountIdAndNccCampaignIdOrderByReceivedAtAsc(accountId, cid);
            if (c.getLeadSource() == null || c.getLeadSource().isBlank()) {
                notes.add("이 캠페인은 사이트 문의 연결(lead_source)이 없어 문의 수를 셀 수 없습니다.");
            } else if (first == null) {
                notes.add("사이트 문의 수집을 연결했지만 아직 들어온 문의가 없습니다. 이전 문의는 메일로만 받아 여기 수치에 없습니다.");
            }

            result.add(new CampaignFacts(cid, c.getName(), c.getBusinessNote(), c.getStatus(), n(c.getDailyBudget()),
                    target, targetSource, todayTotals,
                    sum(points, leadsByDay, yesterday, yesterday),
                    sum(points, leadsByDay, today.minusDays(7), yesterday),
                    sum(points, leadsByDay, today.minusDays(14), yesterday),
                    sum(points, leadsByDay, since30, yesterday),
                    plus(sum(points, leadsByDay, monthStart, yesterday), todayTotals),
                    first != null ? first.getReceivedAt() : null,
                    leadRepository.countByAdAccountIdAndNccCampaignId(accountId, cid),
                    days, kws, queries, competitors(scope, kws, previousRank1, notes), hours, notes,
                    effectiveMaxCpc, maxCpcSource, c.isNightOff(), groupFacts));
        }
        return result;
    }

    /** 광고비가 큰 활성 키워드 몇 개의 경쟁 지표. 네이버가 주는 값만 쓰고 실패하면 비운다. */
    List<CompetitorFact> competitors(AccountScope scope, List<KeywordFact> kws, Map<String, Long> previousRank1,
            List<String> notes) {
        List<String> top = kws.stream().filter(KeywordFact::active)
                .sorted(Comparator.comparingLong(KeywordFact::cost).thenComparingLong(KeywordFact::imp).reversed())
                .map(KeywordFact::keyword).distinct().limit(COMPETITOR_KEYWORDS).toList();
        if (top.isEmpty()) {
            return List.of();
        }
        Map<String, Long> r1 = estimate(scope, top, 1);
        Map<String, Long> r3 = estimate(scope, top, 3);
        Map<String, Long> r5 = estimate(scope, top, 5);
        Map<String, RelatedKeyword> related = new HashMap<>();
        try {
            for (RelatedKeyword k : scope.client().relatedKeywords(top)) {
                related.putIfAbsent(norm(k.keyword()), k);
            }
        } catch (RuntimeException e) {
            log.warn("키워드도구 조회 실패: {}", e.getMessage());
        }
        if (r1.isEmpty() && related.isEmpty()) {
            notes.add("경쟁 지표(순위별 입찰가·검색수)를 네이버에서 받아오지 못했습니다.");
        }
        List<CompetitorFact> result = new ArrayList<>();
        for (String k : top) {
            RelatedKeyword rk = related.get(norm(k));
            result.add(new CompetitorFact(k, rk != null ? rk.totalCount() : 0, rk != null ? rk.competition() : "-",
                    r1.getOrDefault(k, 0L), r3.getOrDefault(k, 0L), r5.getOrDefault(k, 0L),
                    previousRank1 != null ? previousRank1.getOrDefault(k, 0L) : 0L));
        }
        return result;
    }

    private Map<String, Long> estimate(AccountScope scope, List<String> keywords, int rank) {
        try {
            return scope.client().estimateBidForPosition(keywords, rank, "MOBILE");
        } catch (RuntimeException e) {
            log.warn("순위 {} 추정 입찰가 조회 실패: {}", rank, e.getMessage());
            return Map.of();
        }
    }

    static HourShare hourShare(List<KeywordHourAggregate> rows) {
        double total = rows.stream().mapToLong(r -> n(r.salesAmt())).sum();
        if (total <= 0) {
            return new HourShare(0, 0, 0, 0, 0);
        }
        double night = 0, morning = 0, afternoon = 0, evening = 0, mobile = 0;
        for (KeywordHourAggregate r : rows) {
            long cost = n(r.salesAmt());
            int h = r.hour() == null ? 0 : r.hour();
            if (h < 7) {
                night += cost;
            } else if (h < 12) {
                morning += cost;
            } else if (h < 18) {
                afternoon += cost;
            } else {
                evening += cost;
            }
            if (r.device() != null && r.device().toUpperCase(Locale.ROOT).startsWith("M")) {
                mobile += cost;
            }
        }
        return new HourShare(pct(night, total), pct(morning, total), pct(afternoon, total), pct(evening, total), pct(mobile, total));
    }

    private static Totals sum(List<DailyPoint> points, Map<LocalDate, Long> leadsByDay, LocalDate from, LocalDate to) {
        long imp = 0, clk = 0, cost = 0, conv = 0, leads = 0;
        for (DailyPoint p : points) {
            if (p.statDate().isBefore(from) || p.statDate().isAfter(to)) {
                continue;
            }
            imp += n(p.impCnt());
            clk += n(p.clkCnt());
            cost += n(p.salesAmt());
            conv += n(p.ccnt());
        }
        for (Map.Entry<LocalDate, Long> e : leadsByDay.entrySet()) {
            if (!e.getKey().isBefore(from) && !e.getKey().isAfter(to)) {
                leads += e.getValue();
            }
        }
        return new Totals(imp, clk, cost, leads, conv);
    }

    private static Totals plus(Totals a, Totals b) {
        return new Totals(a.imp() + b.imp(), a.clk() + b.clk(), a.cost() + b.cost(), a.leads() + b.leads(),
                a.conversions() + b.conversions());
    }

    private static double pct(double part, double total) {
        return Math.round(part * 1000 / total) / 10.0;
    }

    private static long n(Long v) {
        return v == null ? 0 : v;
    }

    static String norm(String s) {
        return s == null ? "" : s.replace(" ", "").toLowerCase(Locale.ROOT);
    }

    private static boolean same(String a, String b) {
        return a != null && b != null && norm(a).equals(norm(b));
    }
}
