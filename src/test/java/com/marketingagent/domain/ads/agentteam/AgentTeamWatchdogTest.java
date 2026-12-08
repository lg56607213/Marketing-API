package com.marketingagent.domain.ads.agentteam;

import static org.assertj.core.api.Assertions.assertThat;

import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.CampaignFacts;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.DayFact;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.KeywordFact;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.Totals;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class AgentTeamWatchdogTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 8, 9, 0);

    private static CampaignFacts facts(List<DayFact> days, Totals today, Totals last14, List<KeywordFact> kws) {
        return new CampaignFacts("cmp-1", "Mytruck", "", "ELIGIBLE", 35000, 0, null, today, Totals.EMPTY,
                Totals.EMPTY, last14, Totals.EMPTY, Totals.EMPTY, null, 0, days, kws, List.of(), List.of(), null,
                List.of(), 3000, null, false, List.of());
    }

    private static List<DayFact> days(long... imps) {
        List<DayFact> list = new ArrayList<>();
        for (int i = 0; i < imps.length; i++) {
            list.add(new DayFact(NOW.toLocalDate().minusDays(i + 1), imps[i], 0, 0, 0));
        }
        return list;
    }

    private static KeywordFact kw(String k, long imp) {
        return new KeywordFact("nkw-" + k, "grp", k, "g", "ELIGIBLE", 70, imp, 0, 0, 0, 0, 0);
    }

    @Test
    void 사흘_연속_노출_0이면_긴급() {
        List<String> a = AgentTeamService.watchdog(List.of(facts(days(0, 0, 0), Totals.EMPTY, Totals.EMPTY, List.of())), NOW);
        assertThat(a).anyMatch(s -> s.contains("노출이 0") && s.contains("연속"));
    }

    @Test
    void 정상_노출이면_조용() {
        List<String> a = AgentTeamService.watchdog(List.of(facts(days(120, 80, 60), Totals.EMPTY,
                new Totals(260, 10, 30000, 0, 0), List.of())), NOW);
        assertThat(a).isEmpty();
    }

    @Test
    void 돈은_나가는데_문의_0이면_긴급() {
        List<String> a = AgentTeamService.watchdog(List.of(facts(days(100, 100, 100), Totals.EMPTY,
                new Totals(900, 60, 250_000, 0, 0), List.of())), NOW);
        assertThat(a).anyMatch(s -> s.contains("문의 0건"));
    }

    @Test
    void 검색량_없는_키워드_위주면_경고() {
        List<KeywordFact> kws = new ArrayList<>();
        for (int i = 0; i < 9; i++) kws.add(kw("k" + i, 0));
        kws.add(kw("live", 50));
        List<String> a = AgentTeamService.watchdog(List.of(facts(days(5, 5, 5), Totals.EMPTY, Totals.EMPTY, kws)), NOW);
        assertThat(a).anyMatch(s -> s.contains("9개가 14일 동안 노출 0"));
    }

    @Test
    void 꺼진_캠페인은_감시_안함() {
        CampaignFacts f = facts(days(0, 0, 0), Totals.EMPTY, Totals.EMPTY, List.of());
        CampaignFacts off = new CampaignFacts(f.nccCampaignId(), f.name(), "", "PAUSED", 0, 0, null, f.today(),
                f.yesterday(), f.last7(), f.last14(), f.last30(), f.month(), null, 0, f.days(), f.keywords(),
                List.of(), List.of(), null, List.of(), 0, null, false, List.of());
        assertThat(AgentTeamService.watchdog(List.of(off), NOW)).isEmpty();
        assertThat(LocalDate.of(2026, 12, 7)).isEqualTo(NOW.toLocalDate().minusDays(1));
    }
}
