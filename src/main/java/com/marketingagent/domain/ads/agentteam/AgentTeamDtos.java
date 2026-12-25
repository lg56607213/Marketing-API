package com.marketingagent.domain.ads.agentteam;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** 에이전트 팀이 주고받는 자료. 숫자는 모두 코드가 DB·네이버에서 계산한 값이고, AI 는 판단과 글만 쓴다. */
public final class AgentTeamDtos {

    private AgentTeamDtos() {}

    /** 기간 합계. leads 는 광고로 들어온 사이트 문의, conversions 는 네이버 전환 추적. */
    public record Totals(long imp, long clk, long cost, long leads, long conversions) {
        public static final Totals EMPTY = new Totals(0, 0, 0, 0, 0);

        /**
         * 광고 성과 건수. 신청 폼 문의 1건은 사이트 문의와 네이버 전환에 모두 잡히므로 더하지 않고 큰 쪽을 쓴다.
         * (네이버 전환에는 전화 버튼 클릭도 들어 있어 문의보다 많을 수 있고, 추적이 막히면 문의가 더 많을 수 있다)
         */
        public long results() {
            return Math.max(leads, conversions);
        }

        public long cpa() {
            return results() > 0 ? cost / results() : 0;
        }

        public long cpc() {
            return clk > 0 ? cost / clk : 0;
        }

        public double ctr() {
            return imp > 0 ? clk * 100.0 / imp : 0;
        }
    }

    public record DayFact(LocalDate date, long imp, long clk, long cost, long leads) {}

    /** 키워드 한 줄(최근 14일). */
    public record KeywordFact(String nccKeywordId, String nccAdgroupId, String keyword, String adgroup, String status,
            long bid, long imp, long clk, long cost, double avgRank, long leads, long conversions) {
        public boolean active() {
            return status == null || !(status.contains("PAUSED") || status.contains("DELETED") || status.contains("LOCK"));
        }
    }

    public record QueryFact(String query, long imp, long clk, long cost) {}

    /**
     * 경쟁 지표. 네이버가 주는 값만 쓴다: 월 검색수, 경쟁 정도, 순위별 추정 입찰가(모바일).
     * previousRank1Bid 는 지난 실행 때 1위 추정 입찰가(없으면 0).
     */
    public record CompetitorFact(String keyword, long monthlySearches, String competition, long rank1Bid,
            long rank3Bid, long rank5Bid, long previousRank1Bid) {}

    /** 시간대별 광고비 비중(최근 7일, %). */
    public record HourShare(double night, double morning, double afternoon, double evening, double mobile) {}

    /** 자금관리팀의 예산 판단(코드 규칙). verdict: 축소 / 유지 / 확대 */
    public record BudgetAdvice(String nccCampaignId, String campaign, String verdict, long currentDailyBudget,
            long recommendedDailyBudget, long targetCpa, String reason) {
        public boolean changes() {
            return recommendedDailyBudget != currentDailyBudget;
        }
    }

    /** 캠페인(사업) 하나의 근거 수치. */
    public record CampaignFacts(String nccCampaignId, String name, String businessNote, String status, long dailyBudget,
            long targetCpa, String targetCpaSource, Totals today, Totals yesterday, Totals last7, Totals last14,
            Totals last30, Totals month, LocalDateTime leadsTrackingSince, long leadsTotal, List<DayFact> days,
            List<KeywordFact> keywords, List<QueryFact> queries, List<CompetitorFact> competitors, HourShare hours,
            List<String> dataNotes, long maxCpc, String maxCpcSource, boolean nightOff, List<AdgroupFact> adgroups) {}

    /** 광고그룹 한 줄. 총괄기획자가 새 키워드를 어디에 넣을지 고를 때 쓴다. */
    public record AdgroupFact(String nccAdgroupId, String name, String status, long bid, int keywords, int activeKeywords) {}

    /** 팀 하나의 보고. */
    public record TeamReport(String team, String summary, List<String> points) {}

    /** 총괄기획자가 결정한 조치 하나와 실행 결과. status: 반영됨 / 기록만 / 실패 / 보류 */
    public record ActionRecord(String type, String campaign, String target, String before, String after,
            String reason, String status) {}

    public record RunResult(Long id, LocalDateTime ranAt, String trigger, String summary, List<CampaignFacts> campaigns,
            List<BudgetAdvice> budget, List<TeamReport> reports, List<ActionRecord> actions, List<String> todo,
            boolean aiUsed, boolean mailed, String mailNote) {}

    /** 화면 목록용 */
    public record RunListItem(Long id, LocalDateTime ranAt, String trigger, String summary, int actionsApplied,
            boolean mailed) {}
}
