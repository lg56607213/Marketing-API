package com.marketingagent.domain.ads.agentteam;

import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.BudgetAdvice;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.CampaignFacts;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.CompetitorFact;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.KeywordFact;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.QueryFact;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.Totals;
import java.util.Collection;
import java.util.List;
import java.util.Map;

/** AI 팀들에게 줄 근거 자료를 글로 정리한다. 모든 팀이 같은 자료를 본다. */
final class AgentTeamFactsText {

    static final int KEYWORD_LINES = 40;

    private AgentTeamFactsText() {}

    static String render(List<CampaignFacts> facts, List<BudgetAdvice> advice, Collection<KeywordFact> pauseCandidates,
            Map<String, List<QueryFact>> excludeCandidates) {
        StringBuilder b = new StringBuilder();
        for (CampaignFacts f : facts) {
            b.append("\n=== 캠페인: ").append(f.name()).append(" (campaignId ").append(f.nccCampaignId()).append(") ===\n");
            b.append("상품·고객: ").append(f.businessNote() == null ? "(설명 없음)" : f.businessNote()).append('\n');
            b.append(String.format("상태 %s · 일예산 %,d원 · 목표 전환당 비용 %,d원(%s)%n", f.status(), f.dailyBudget(), f.targetCpa(),
                    f.targetCpaSource()));
            b.append(String.format("클릭 1회 최대 금액(실시간 입찰 상한): %,d원(%s) · 새벽 0~7시 차단: %s%n", f.maxCpc(), f.maxCpcSource(),
                    f.nightOff() ? "켜짐" : "꺼짐"));
            b.append("광고그룹: ");
            f.adgroups().forEach(g -> b.append(String.format("%s(adgroupId %s, 그룹입찰 %,d원, 키워드 %d개 중 켜짐 %d); ", g.name(), g.nccAdgroupId(),
                    g.bid(), g.keywords(), g.activeKeywords())));
            b.append('\n');
            line(b, "오늘(지금까지)", f.today());
            line(b, "어제", f.yesterday());
            line(b, "최근 7일", f.last7());
            line(b, "최근 14일", f.last14());
            line(b, "최근 30일", f.last30());
            line(b, "이번 달", f.month());
            b.append(String.format("문의 수집 시작: %s · 누적 문의 %d건%n",
                    f.leadsTrackingSince() == null ? "아직 없음" : f.leadsTrackingSince().toString(), f.leadsTotal()));
            b.append(String.format("광고비 시간대 비중(7일): 새벽0~6시 %.1f%% · 오전7~11시 %.1f%% · 오후12~17시 %.1f%% · 저녁18~23시 %.1f%% · 모바일 %.1f%%%n",
                    f.hours().night(), f.hours().morning(), f.hours().afternoon(), f.hours().evening(), f.hours().mobile()));
            b.append("일별(최근 14일, 날짜 광고비/클릭/문의): ");
            f.days().forEach(d -> b.append(String.format("%s %,d/%d/%d; ", d.date().toString().substring(5), d.cost(), d.clk(), d.leads())));
            b.append('\n');
            b.append("키워드(최근 14일, 광고비순): keywordId | 키워드 | 광고그룹 | 상태 | 입찰가 | 노출 | 클릭 | 광고비 | 평균순위 | 문의 | 전환\n");
            f.keywords().stream().limit(KEYWORD_LINES).forEach(k -> b.append(String.format("- %s | %s | %s | %s | %,d | %d | %d | %,d | %.1f | %d | %d%n",
                    k.nccKeywordId(), k.keyword(), k.adgroup(), k.status(), k.bid(), k.imp(), k.clk(), k.cost(), k.avgRank(), k.leads(), k.conversions())));
            String others = f.keywords().stream().skip(KEYWORD_LINES).filter(KeywordFact::active)
                    .map(k -> k.keyword() + "(" + k.nccKeywordId() + ")").collect(java.util.stream.Collectors.joining(", "));
            if (!others.isEmpty()) {
                b.append("그 밖의 켜진 키워드(14일 실적 거의 없음): ").append(others).append('\n');
            }
            long idle = f.keywords().stream().filter(KeywordFact::active).filter(k -> k.imp() == 0).count();
            b.append(String.format("(활성 키워드 중 14일 노출 0회: %d개, 전체 키워드 %d개)%n", idle, f.keywords().size()));
            b.append("실제 검색어(최근 14일, 광고비순): ");
            f.queries().forEach(q -> b.append(String.format("%s(클릭%d/%,d원); ", q.query(), q.clk(), q.cost())));
            b.append('\n');
            b.append("경쟁 지표(모바일): 키워드 | 월검색수 | 경쟁정도 | 1위/3위/5위 추정입찰가 | 지난번 1위 입찰가\n");
            for (CompetitorFact c : f.competitors()) {
                b.append(String.format("- %s | %,d | %s | %,d/%,d/%,d | %s%n", c.keyword(), c.monthlySearches(), c.competition(),
                        c.rank1Bid(), c.rank3Bid(), c.rank5Bid(), c.previousRank1Bid() > 0 ? String.format("%,d", c.previousRank1Bid()) : "기록 없음"));
            }
            f.dataNotes().forEach(n -> b.append("※ ").append(n).append('\n'));
        }
        b.append("\n=== 예산 규칙 판단(자금관리팀 규칙) ===\n");
        for (BudgetAdvice a : advice) {
            b.append(String.format("- %s (campaignId %s): %s, 일예산 %,d원 → %,d원. %s%n", a.campaign(), a.nccCampaignId(), a.verdict(),
                    a.currentDailyBudget(), a.recommendedDailyBudget(), a.reason()));
        }
        b.append("\n=== 중지 후보 키워드(14일 클릭 5회·광고비 3만 원 이상, 문의 0) ===\n");
        if (pauseCandidates.isEmpty()) {
            b.append("(없음)\n");
        }
        pauseCandidates.forEach(k -> b.append(String.format("- keywordId %s | %s | %s | 클릭 %d | 광고비 %,d원%n", k.nccKeywordId(),
                k.keyword(), k.adgroup(), k.clk(), k.cost())));
        b.append("\n=== 제외 후보 검색어(14일 광고비 3천 원 이상, 등록 키워드 아님) ===\n");
        if (excludeCandidates.isEmpty()) {
            b.append("(없음)\n");
        }
        excludeCandidates.forEach((cid, list) -> list.forEach(q -> b.append(String.format("- campaignId %s | %s | 클릭 %d | 광고비 %,d원%n",
                cid, q.query(), q.clk(), q.cost()))));
        return b.toString();
    }

    private static void line(StringBuilder b, String label, Totals t) {
        b.append(String.format("%s: 노출 %,d · 클릭 %,d · 광고비 %,d원 · CPC %,d원 · 문의 %d · 네이버전환 %d%s%n", label, t.imp(), t.clk(),
                t.cost(), t.cpc(), t.leads(), t.conversions(), t.results() > 0 ? String.format(" · 전환당 %,d원", t.cpa()) : ""));
    }
}
