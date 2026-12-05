package com.marketingagent.domain.ads.agentteam;

import java.time.LocalDateTime;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface LeadRepository extends JpaRepository<Lead, Long> {

    List<Lead> findByAdAccountIdAndReceivedAtGreaterThanEqualOrderByReceivedAtDesc(Long adAccountId, LocalDateTime since);

    long countByAdAccountIdAndNccCampaignId(Long adAccountId, String nccCampaignId);

    Lead findFirstByAdAccountIdAndNccCampaignIdOrderByReceivedAtAsc(Long adAccountId, String nccCampaignId);
}
