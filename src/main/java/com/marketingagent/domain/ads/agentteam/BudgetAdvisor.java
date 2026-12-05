package com.marketingagent.domain.ads.agentteam;

import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.BudgetAdvice;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.CampaignFacts;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.Totals;
import java.time.LocalDateTime;

/**
 * 자금관리팀의 예산 판단 규칙. 돈이 오가는 결정이라 AI 가 아니라 정해진 규칙으로 계산하고, AI 는 이유를 읽기 쉽게 풀어 쓸 뿐이다.
 *
 * <ul>
 *   <li>최근 14일 광고비가 목표 전환당 비용의 2배를 넘었는데 문의·전환이 0건이면 일예산을 30% 줄인다(최저 1만 원).</li>
 *   <li>문의가 있으면 전환당 비용으로 본다: 목표의 1.5배보다 비싸면 20% 줄이고, 목표 이하인데 예산을 거의 다 쓰면 20% 늘린다.</li>
 *   <li>줄인 뒤 3일, 늘린 뒤 7일은 결과를 지켜본다. 매일 복리로 깎이거나 불어나는 것을 막는다.</li>
 *   <li>그 밖에는 유지한다.</li>
 * </ul>
 */
public final class BudgetAdvisor {

    static final long MIN_DAILY_BUDGET = 10_000;
    static final long UNIT = 1_000;
    static final double CUT_NO_RESULT = 0.7;
    static final double CUT_EXPENSIVE = 0.8;
    static final double RAISE = 1.2;
    static final int CUT_COOLDOWN_DAYS = 3;
    static final int RAISE_COOLDOWN_DAYS = 7;

    private BudgetAdvisor() {}

    /**
     * @param lastChange   이 캠페인 일예산을 마지막으로 바꾼 시각(에이전트 팀 기록 기준, 없으면 null)
     * @param lastWasCut   마지막 변경이 축소였는지
     */
    public static BudgetAdvice advise(CampaignFacts f, LocalDateTime now, LocalDateTime lastChange, boolean lastWasCut) {
        long current = f.dailyBudget();
        long target = f.targetCpa();
        Totals t = f.last14();
        if (current <= 0) {
            return keep(f, "일예산이 걸려 있지 않아 금액을 판단할 수 없습니다. 네이버 광고 관리에서 일예산을 먼저 걸어야 합니다.");
        }
        if (t.results() == 0) {
            if (t.cost() < target * 2) {
                return keep(f, String.format("최근 14일 광고비 %,d원으로 아직 판단할 만큼 쓰지 않았습니다(기준: 목표 전환당 비용 %,d원의 2배). 유지하며 지켜봅니다.",
                        t.cost(), target));
            }
            if (cooling(now, lastChange, CUT_COOLDOWN_DAYS)) {
                return keep(f, String.format("최근 14일 광고비 %,d원에 문의 0건이지만 %s에 이미 일예산을 바꿨으므로 %d일간 결과를 지켜봅니다.",
                        t.cost(), lastChange.toLocalDate(), CUT_COOLDOWN_DAYS));
            }
            long next = cut(current, CUT_NO_RESULT);
            if (next >= current) {
                return keep(f, String.format("문의 0건이지만 이미 최저 일예산(%,d원)이라 더 줄이지 않습니다. 키워드와 랜딩을 고쳐야 합니다.", MIN_DAILY_BUDGET));
            }
            return new BudgetAdvice(f.nccCampaignId(), f.name(), "축소", current, next, target,
                    String.format("최근 14일 광고비 %,d원(클릭 %,d회)을 썼는데 문의·전환이 0건입니다. 목표 전환당 비용 %,d원의 2배를 넘게 써도 성과가 없어 "
                            + "일예산을 %,d원 → %,d원(-30%%)으로 줄이고, 아낀 돈이 남는 동안 키워드와 랜딩을 고칩니다.",
                            t.cost(), t.clk(), target, current, next));
        }
        long cpa = t.cpa();
        if (cpa > target * 1.5) {
            if (cooling(now, lastChange, CUT_COOLDOWN_DAYS)) {
                return keep(f, String.format("전환당 비용 %,d원으로 목표(%,d원)보다 비싸지만 최근에 일예산을 바꿔 결과를 지켜봅니다.", cpa, target));
            }
            long next = cut(current, CUT_EXPENSIVE);
            if (next < current) {
                return new BudgetAdvice(f.nccCampaignId(), f.name(), "축소", current, next, target,
                        String.format("최근 14일 문의·전환 %d건, 전환당 비용 %,d원으로 목표 %,d원의 1.5배를 넘습니다. 일예산을 %,d원 → %,d원(-20%%)으로 줄입니다.",
                                t.results(), cpa, target, current, next));
            }
        }
        boolean exhausted = f.last7().cost() / 7.0 >= current * 0.9;
        if (cpa <= target && exhausted) {
            if (cooling(now, lastChange, lastWasCut ? CUT_COOLDOWN_DAYS : RAISE_COOLDOWN_DAYS)) {
                return keep(f, String.format("전환당 비용 %,d원으로 목표 이하이고 예산도 다 쓰지만, 최근에 일예산을 바꿔 결과를 지켜봅니다.", cpa));
            }
            long next = (long) Math.ceil(current * RAISE / UNIT) * UNIT;
            return new BudgetAdvice(f.nccCampaignId(), f.name(), "확대", current, next, target,
                    String.format("최근 14일 문의·전환 %d건, 전환당 비용 %,d원으로 목표 %,d원 이하이고 일예산을 거의 다 씁니다. 일예산을 %,d원 → %,d원(+20%%)으로 늘립니다.",
                            t.results(), cpa, target, current, next));
        }
        return keep(f, String.format("최근 14일 문의·전환 %d건, 전환당 비용 %,d원(목표 %,d원). 지금 예산을 유지합니다.", t.results(), cpa, target));
    }

    private static boolean cooling(LocalDateTime now, LocalDateTime lastChange, int days) {
        return lastChange != null && lastChange.isAfter(now.minusDays(days));
    }

    static long cut(long current, double ratio) {
        long next = (long) (current * ratio) / UNIT * UNIT;
        return Math.min(current, Math.max(MIN_DAILY_BUDGET, next));
    }

    private static BudgetAdvice keep(CampaignFacts f, String reason) {
        return new BudgetAdvice(f.nccCampaignId(), f.name(), "유지", f.dailyBudget(), f.dailyBudget(), f.targetCpa(), reason);
    }
}
