package com.marketingagent.domain.ads.agentteam;

import static org.assertj.core.api.Assertions.assertThat;

import com.marketingagent.domain.ads.AdCampaign;
import com.marketingagent.domain.ads.AdCampaignRepository;
import com.marketingagent.domain.ads.AdSyncService;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.RunResult;
import com.marketingagent.support.TestAccounts;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/** 에이전트 팀 한 바퀴: 사이트 문의 수신 → 캠페인별 근거 수치 → 팀 보고 4개 → 기록 → 보고 메일 본문. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:agentteam;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "naver.searchad.provider=stub",
        "app.leads.token=test-lead-token",
        "app.agent-team.trigger-token=test-trigger-token"
})
class AgentTeamServiceTest {

    private static final long OWNER = 7301L;

    @Autowired
    private TestAccounts accounts;
    @Autowired
    private AdSyncService adSyncService;
    @Autowired
    private AdCampaignRepository campaignRepository;
    @Autowired
    private LeadController leadController;
    @Autowired
    private LeadRepository leadRepository;
    @Autowired
    private AgentTeamService service;
    @Autowired
    private AgentTeamController controller;
    @Autowired
    private AgentTeamMail mail;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private AgentTeamRunRepository runRepository;
    @Autowired
    private com.fasterxml.jackson.databind.ObjectMapper objectMapper;

    @Test
    void oneCycleCollectsFactsReportsAndRecords() {
        accounts.runAs(OWNER, acc -> {
            adSyncService.sync(acc, 3);
            AdCampaign campaign = campaignRepository.findByAdAccountIdOrderByNameAsc(acc).get(0);
            jdbc.update("update ad_campaigns set lead_source = 'testsite' where ad_account_id = ? and ncc_campaign_id = ?",
                    acc, campaign.getNccCampaignId());

            // 토큰이 틀리면 받지 않고, 맞으면 그 캠페인 문의로 쌓는다
            assertThat(leadController.receive("wrong", new LeadController.LeadRequest("testsite", "quote", null, null, null,
                    null, null, null)).getStatusCode().value()).isEqualTo(403);
            assertThat(leadController.receive("test-lead-token", new LeadController.LeadRequest("testsite", "quote", "화물차리스",
                    null, "naver", "화물차리스", "M", "/quote")).getStatusCode().is2xxSuccessful()).isTrue();
            assertThat(leadRepository.findAll()).anySatisfy(l -> {
                assertThat(l.getAdAccountId()).isEqualTo(acc);
                assertThat(l.getNccCampaignId()).isEqualTo(campaign.getNccCampaignId());
                assertThat(l.fromAd()).isTrue();
            });

            // 광고와 상관없이 들어온 문의는 누적 수에만 남고 광고 성과에는 넣지 않는다
            leadController.receive("test-lead-token", new LeadController.LeadRequest("testsite", "quote", null, null,
                    "google.com", null, "M", "/quote"));

            RunResult r = service.run(acc, "MANUAL", false);

            assertThat(r.id()).isNotNull();
            assertThat(r.campaigns()).isNotEmpty();
            assertThat(r.budget()).hasSameSizeAs(r.campaigns());
            assertThat(r.reports()).extracting(AgentTeamDtos.TeamReport::team)
                    .containsExactly("마케팅 기획팀", "마케팅팀", "자금관리팀", "총괄기획자");
            assertThat(r.campaigns().stream().filter(f -> f.nccCampaignId().equals(campaign.getNccCampaignId())))
                    .singleElement()
                    .satisfies(f -> {
                        assertThat(f.today().leads()).isEqualTo(1);
                        assertThat(f.leadsTotal()).isEqualTo(2);
                    });
            // 메일은 요청하지 않았고 바뀐 것도 없으면 보내지 않는다
            assertThat(service.runs(acc)).first().satisfies(item -> assertThat(item.id()).isEqualTo(r.id()));
            RunResult again = service.detail(acc, r.id());
            assertThat(again.campaigns()).hasSameSizeAs(r.campaigns());

            AgentTeamMail.Mail m = mail.build("테스트 업체", again);
            assertThat(m.subject()).contains("총괄");
            assertThat(m.html()).contains("1. 소요 자금 대비 성과").contains("2. 키워드별").contains("3. 마케팅 현황 분석")
                    .contains("4. 경쟁사 동향").contains("자금관리팀");
        });
    }

    @Test
    void budgetChangeIsRememberedPastTwentyRuns() {
        accounts.runAs(OWNER + 2, acc -> {
            adSyncService.sync(acc, 3);
            AdCampaign c = campaignRepository.findByAdAccountIdOrderByNameAsc(acc).get(0);
            LocalDateTime changed = LocalDateTime.now().minusDays(5);
            var advice = new AgentTeamDtos.BudgetAdvice(c.getNccCampaignId(), c.getName(), "확대", 8_000, 10_000, 100_000, "늘림");
            var action = new AgentTeamDtos.ActionRecord("일예산", c.getName(), c.getName(), "8,000원", "10,000원", "늘림", "반영됨");
            saveRun(acc, changed, List.of(advice), List.of(action));
            for (int i = 1; i <= 25; i++) {
                saveRun(acc, changed.plusHours(3L * i), List.of(), List.of());
            }
            assertThat(service.lastBudgetChange(acc, c.getNccCampaignId(), LocalDateTime.now()).at()).isNotNull();
        });
    }

    private void saveRun(Long acc, LocalDateTime at, List<AgentTeamDtos.BudgetAdvice> advice,
            List<AgentTeamDtos.ActionRecord> actions) {
        try {
            String json = objectMapper.writeValueAsString(new RunResult(null, at, "SCHEDULE", "기록", List.of(), advice,
                    List.of(), actions, List.of(), false, false, null));
            runRepository.save(new AgentTeamRun(acc, at, "SCHEDULE", "기록", actions.size(), false, json));
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void publicTriggerNeedsTokenAndDelegatedAccount() {
        Long acc = accounts.id(OWNER + 1);
        assertThat(controller.trigger("nope", acc, false).getStatusCode().value()).isEqualTo(403);
        // 맡긴 계정 목록(app.agent-team.account-ids)에 없으면 돌지 않는다
        assertThat(controller.trigger("test-trigger-token", acc, false).getStatusCode().value()).isEqualTo(400);
    }

    @Test
    void candidatesSkipPausedKeywordsAndRegisteredQueries() {
        var kw = List.of(
                new AgentTeamDtos.KeywordFact("k1", "g1", "화물차리스", "리스", "ELIGIBLE", 2000, 500, 10, 60_000, 3.0, 0, 0),
                new AgentTeamDtos.KeywordFact("k2", "g1", "중고화물차", "리스", "PAUSED", 2000, 500, 30, 120_000, 3.0, 0, 0),
                new AgentTeamDtos.KeywordFact("k3", "g1", "탑차리스", "리스", "ELIGIBLE", 2000, 50, 2, 8_000, 3.0, 0, 0));
        var queries = List.of(new AgentTeamDtos.QueryFact("화물차 리스", 100, 3, 20_000),
                new AgentTeamDtos.QueryFact("중고화물차", 80, 5, 30_000),
                new AgentTeamDtos.QueryFact("이메일보내는법", 50, 2, 9_000),
                new AgentTeamDtos.QueryFact("싼검색", 5, 1, 500));
        var f = new AgentTeamDtos.CampaignFacts("cmp-1", "Mytruck", null, "ELIGIBLE", 50_000, 100_000, "기본값",
                AgentTeamDtos.Totals.EMPTY, AgentTeamDtos.Totals.EMPTY, AgentTeamDtos.Totals.EMPTY, AgentTeamDtos.Totals.EMPTY,
                AgentTeamDtos.Totals.EMPTY, AgentTeamDtos.Totals.EMPTY, null, 0, List.of(), kw, queries, List.of(),
                new AgentTeamDtos.HourShare(0, 0, 0, 0, 0), List.of(), 3000, "계산", false, List.of());

        assertThat(AgentTeamService.pauseCandidates(List.of(f))).containsOnlyKeys("k1");
        assertThat(AgentTeamService.excludeCandidates(List.of(f)).get("cmp-1"))
                .extracting(AgentTeamDtos.QueryFact::query).containsExactly("중고화물차", "이메일보내는법");
    }

    @Test
    void directorPowersStayInsideGuardrails() {
        // 입찰 상한: 한 번에 0.5~2배, 목표 전환당 비용의 1/5 이하
        assertThat(AgentTeamService.clampMaxCpc(3_300, 7_000, 100_000)).isEqualTo(6_600);
        assertThat(AgentTeamService.clampMaxCpc(3_300, 50_000, 100_000)).isEqualTo(6_600);
        assertThat(AgentTeamService.clampMaxCpc(10_000, 30_000, 100_000)).isEqualTo(20_000);
        assertThat(AgentTeamService.clampMaxCpc(6_000, 100, 100_000)).isEqualTo(3_000);
        assertThat(AgentTeamService.clampMaxCpc(0, 9_000, 100_000)).isEqualTo(5_000);
        // 새 키워드 입찰가: 4위 추정가 +10%, 10원 올림, 70원~상한
        assertThat(AgentTeamService.positionBid(1_750, 3_000)).isEqualTo(1_930);
        assertThat(AgentTeamService.positionBid(70, 3_000)).isEqualTo(80);
        assertThat(AgentTeamService.positionBid(2_910, 3_000)).isEqualTo(3_000);
        assertThat(AgentTeamService.positionBid(10, 3_000)).isEqualTo(70);
        // 새벽 차단 시간: 0~7시
        assertThat(AgentTeamNightGuard.isNight(0, 0, 7)).isTrue();
        assertThat(AgentTeamNightGuard.isNight(6, 0, 7)).isTrue();
        assertThat(AgentTeamNightGuard.isNight(7, 0, 7)).isFalse();
        assertThat(AgentTeamNightGuard.isNight(23, 22, 6)).isTrue();
        // 취급하지 않는 중고 키워드는 추가하지 않는다
        var f = new AgentTeamDtos.CampaignFacts("cmp-1", "Mytruck", "화물차 신차 리스. 중고 미취급", "ELIGIBLE", 50_000, 100_000, "기본값",
                AgentTeamDtos.Totals.EMPTY, AgentTeamDtos.Totals.EMPTY, AgentTeamDtos.Totals.EMPTY, AgentTeamDtos.Totals.EMPTY,
                AgentTeamDtos.Totals.EMPTY, AgentTeamDtos.Totals.EMPTY, null, 0, List.of(), List.of(), List.of(), List.of(),
                new AgentTeamDtos.HourShare(0, 0, 0, 0, 0), List.of(), 3000, "계산", false, List.of());
        assertThat(AgentTeamService.forbidden(f, "중고트럭리스")).isTrue();
        assertThat(AgentTeamService.forbidden(f, "탑차리스")).isFalse();
    }
}
