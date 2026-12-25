package com.marketingagent.domain.ads.agentteam;

import java.time.LocalDateTime;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AgentTeamRunRepository extends JpaRepository<AgentTeamRun, Long> {

    List<AgentTeamRun> findTop20ByAdAccountIdOrderByIdDesc(Long adAccountId);

    List<AgentTeamRun> findByAdAccountIdAndRanAtGreaterThanEqualOrderByIdDesc(Long adAccountId, LocalDateTime since);
}
