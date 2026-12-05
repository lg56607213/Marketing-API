package com.marketingagent.domain.ads.agentteam;

import com.marketingagent.common.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 에이전트 팀이 한 번 돌 때의 기록. 근거 수치·팀별 보고·총괄 결정·실행 결과를 JSON 으로 통째로 보관한다. */
@Entity
@Getter
@NoArgsConstructor
@Table(name = "agent_team_runs")
public class AgentTeamRun extends BaseEntity {

    @Column(name = "ad_account_id", nullable = false)
    private Long adAccountId;

    @Column(name = "ran_at", nullable = false)
    private LocalDateTime ranAt;

    /** SCHEDULE(정기) / MANUAL(화면·요청) */
    @Column(name = "run_trigger", nullable = false, length = 20)
    private String runTrigger;

    @Column(nullable = false, length = 500)
    private String summary;

    @Column(name = "actions_applied", nullable = false)
    private int actionsApplied;

    @Column(nullable = false)
    private boolean mailed;

    @Lob
    @Column(name = "content_json", nullable = false, columnDefinition = "LONGTEXT")
    private String contentJson;

    public AgentTeamRun(Long adAccountId, LocalDateTime ranAt, String runTrigger, String summary, int actionsApplied,
            boolean mailed, String contentJson) {
        this.adAccountId = adAccountId;
        this.ranAt = ranAt;
        this.runTrigger = runTrigger;
        this.summary = summary.length() > 500 ? summary.substring(0, 500) : summary;
        this.actionsApplied = actionsApplied;
        this.mailed = mailed;
        this.contentJson = contentJson;
    }
}
