package com.marketingagent.domain.ads.agentteam;

import java.util.Arrays;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** 에이전트 팀 설정. 맡길 광고 계정을 명시한 경우에만 돈다(기본은 아무 계정도 맡지 않음). */
@Component
public class AgentTeamProperties {

    private final List<Long> accountIds;
    private final String triggerToken;
    private final String leadToken;
    private final int dailyMailHour;

    public AgentTeamProperties(@Value("${app.agent-team.account-ids:}") String accountIds,
            @Value("${app.agent-team.trigger-token:}") String triggerToken,
            @Value("${app.leads.token:}") String leadToken,
            @Value("${app.agent-team.daily-mail-hour:9}") int dailyMailHour) {
        this.accountIds = Arrays.stream(accountIds.split(",")).map(String::trim).filter(s -> s.matches("\\d+"))
                .map(Long::valueOf).toList();
        this.triggerToken = triggerToken == null ? "" : triggerToken.trim();
        this.leadToken = leadToken == null ? "" : leadToken.trim();
        this.dailyMailHour = dailyMailHour;
    }

    public List<Long> accountIds() {
        return accountIds;
    }

    public String triggerToken() {
        return triggerToken;
    }

    public String leadToken() {
        return leadToken;
    }

    public int dailyMailHour() {
        return dailyMailHour;
    }
}
