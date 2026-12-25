package com.marketingagent.domain.ads.agentteam;

import static org.assertj.core.api.Assertions.assertThat;

import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.BudgetAdvice;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.CampaignFacts;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.HourShare;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.Totals;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 자금관리팀 예산 규칙: 돈만 쓰고 문의가 없으면 줄이고, 효율이 좋으면 늘리고, 바꾼 뒤에는 지켜본다. */
class BudgetAdvisorTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 5, 12, 0);

    private static CampaignFacts facts(long dailyBudget, long target, Totals last7, Totals last14) {
        return new CampaignFacts("cmp-1", "Mytruck", null, "ELIGIBLE", dailyBudget, target, "기본값(설정 전)", Totals.EMPTY,
                Totals.EMPTY, last7, last14, last14, last14, null, 0, List.of(), List.of(), List.of(), List.of(),
                new HourShare(0, 0, 0, 0, 0), List.of(), 3000, "계산", false, List.of());
    }

    @Test
    void spendingWithoutAnyInquiryCutsBudgetBy30Percent() {
        // 14일 49만 원, 문의 0건 — 지금 마이트럭 상황
        BudgetAdvice a = BudgetAdvisor.advise(facts(50_000, 100_000, new Totals(4000, 90, 300_000, 0, 0),
                new Totals(8000, 195, 496_000, 0, 0)), NOW, null, false);
        assertThat(a.verdict()).isEqualTo("축소");
        assertThat(a.recommendedDailyBudget()).isEqualTo(35_000);
        assertThat(a.reason()).contains("496,000원").contains("0건");
    }

    @Test
    void tooLittleSpendIsKeptToCollectData() {
        BudgetAdvice a = BudgetAdvisor.advise(facts(50_000, 100_000, new Totals(100, 5, 50_000, 0, 0),
                new Totals(200, 10, 150_000, 0, 0)), NOW, null, false);
        assertThat(a.verdict()).isEqualTo("유지");
        assertThat(a.changes()).isFalse();
    }

    @Test
    void waitsThreeDaysAfterACutBeforeCuttingAgain() {
        CampaignFacts f = facts(35_000, 100_000, new Totals(4000, 90, 245_000, 0, 0), new Totals(8000, 195, 490_000, 0, 0));
        assertThat(BudgetAdvisor.advise(f, NOW, NOW.minusDays(1), true).verdict()).isEqualTo("유지");
        assertThat(BudgetAdvisor.advise(f, NOW, NOW.minusDays(4), true).recommendedDailyBudget()).isEqualTo(24_000);
    }

    @Test
    void sameInquiryInBothTrackersIsCountedOnce() {
        // 문의 2건이 사이트와 네이버에 모두 잡혔다: 4건(17만 5천 원)이 아니라 2건(35만 원)
        Totals t = new Totals(10000, 200, 700_000, 2, 2);
        assertThat(t.results()).isEqualTo(2);
        assertThat(t.cpa()).isEqualTo(350_000);
        // 전화 클릭까지 잡힌 네이버 전환이 더 많으면 그 수를 쓴다
        assertThat(new Totals(0, 0, 0, 1, 3).results()).isEqualTo(3);
    }

    @Test
    void neverGoesBelowTheFloor() {
        CampaignFacts f = facts(10_000, 50_000, new Totals(1000, 20, 70_000, 0, 0), new Totals(2000, 40, 140_000, 0, 0));
        BudgetAdvice a = BudgetAdvisor.advise(f, NOW, null, false);
        assertThat(a.recommendedDailyBudget()).isEqualTo(10_000);
        assertThat(a.changes()).isFalse();
    }

    @Test
    void efficientAndBudgetLimitedRaisesBy20Percent() {
        // 7일 동안 일예산 3만 원을 다 쓰고 14일 문의 6건(건당 7만 원) — 목표 10만 원보다 싸다
        BudgetAdvice a = BudgetAdvisor.advise(facts(30_000, 100_000, new Totals(5000, 100, 210_000, 3, 0),
                new Totals(10000, 200, 420_000, 6, 0)), NOW, null, false);
        assertThat(a.verdict()).isEqualTo("확대");
        assertThat(a.recommendedDailyBudget()).isEqualTo(36_000);
    }

    @Test
    void expensiveConversionsCutBy20Percent() {
        BudgetAdvice a = BudgetAdvisor.advise(facts(50_000, 100_000, new Totals(5000, 100, 350_000, 1, 0),
                new Totals(10000, 200, 700_000, 2, 0)), NOW, null, false);
        assertThat(a.verdict()).isEqualTo("축소");
        assertThat(a.recommendedDailyBudget()).isEqualTo(40_000);
    }
}
