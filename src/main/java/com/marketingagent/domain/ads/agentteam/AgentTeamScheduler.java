package com.marketingagent.domain.ads.agentteam;

import com.marketingagent.common.security.SystemTask;
import java.time.LocalTime;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 에이전트 팀 정기 실행. 기본은 하루 7번(0·6·9·12·15·18·21시 20분) 돌고, 아침(기본 9시) 실행은 실행한 것이 없어도 보고 메일을 보낸다.
 * 다른 시각에는 실제로 바꾼 것이 있을 때만 메일을 보낸다. 입찰가는 기존 실시간 입찰(매시간 10분)이 맡는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.agent-team.enabled", havingValue = "true")
public class AgentTeamScheduler {

    private final AgentTeamService service;
    private final AgentTeamProperties properties;

    @Scheduled(cron = "${app.agent-team.cron:0 20 0,6,9,12,15,18,21 * * *}", zone = "Asia/Seoul")
    public void runScheduled() {
        boolean morning = LocalTime.now(java.time.ZoneId.of("Asia/Seoul")).getHour() == properties.dailyMailHour();
        for (Long accountId : properties.accountIds()) {
            SystemTask.runFor(accountId, () -> {
                try {
                    service.run(accountId, "SCHEDULE", morning);
                } catch (Exception e) {
                    log.error("에이전트 팀 실행 실패: 계정 {}", accountId, e);
                }
            });
        }
    }
}
