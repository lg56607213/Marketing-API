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
    private final String directorModel;
    private final String teamModel;
    private final long maxCpcCap;

    public AgentTeamProperties(@Value("${app.agent-team.account-ids:}") String accountIds,
            @Value("${app.agent-team.trigger-token:}") String triggerToken,
            @Value("${app.leads.token:}") String leadToken,
            @Value("${app.agent-team.daily-mail-hour:9}") int dailyMailHour,
            @Value("${app.agent-team.director-model:}") String directorModel,
            @Value("${app.agent-team.team-model:}") String teamModel,
            @Value("${app.agent-team.max-cpc-cap:0}") long maxCpcCap) {
        this.maxCpcCap = Math.max(0, maxCpcCap);
        this.directorModel = directorModel == null || directorModel.isBlank() ? null : directorModel.trim();
        this.teamModel = teamModel == null || teamModel.isBlank() ? null : teamModel.trim();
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

    /** 총괄기획자가 쓰는 모델. 비우면 기본 모델(ANTHROPIC_MODEL). */
    public String directorModel() {
        return directorModel;
    }

    /** 기획팀·마케팅팀·자금관리팀이 쓰는 모델. 비우면 기본 모델. */
    public String teamModel() {
        return teamModel;
    }

    /** 총괄기획자가 올릴 수 있는 클릭 1회 최대 금액의 절대 상한(원). 0 이면 따로 두지 않음. */
    public long maxCpcCap() {
        return maxCpcCap;
    }

    /** 운영을 통째로 맡긴 계정인지. */
    public boolean delegated(Long accountId) {
        return accountId != null && accountIds.contains(accountId);
    }
}
