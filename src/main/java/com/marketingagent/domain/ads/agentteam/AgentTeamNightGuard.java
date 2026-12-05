package com.marketingagent.domain.ads.agentteam;

import com.marketingagent.common.security.SystemTask;
import com.marketingagent.domain.ads.AdCampaign;
import com.marketingagent.domain.ads.AdCampaignRepository;
import com.marketingagent.domain.ads.account.AccountScope;
import com.marketingagent.domain.ads.account.AdAccountService;
import com.marketingagent.integration.naver.dto.NccCampaign;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 새벽 차단. 총괄기획자가 night_off 로 정한 캠페인을 새벽(기본 0~7시)에 끄고 아침에 다시 켠다.
 * 네이버 API 로 요일·시간 노출 설정을 바꿀 수 없는 계정이 있어, 10분마다 캠페인을 직접 끄고 켜는 방식으로 한다.
 *
 * <p>지키는 선: 사람이 이미 꺼 둔 캠페인은 건드리지 않는다. 아침에는 에이전트가 끈 표시(night_paused)가 있는 것만 켠다.
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "app.agent-team.enabled", havingValue = "true")
public class AgentTeamNightGuard {

    private final AgentTeamProperties properties;
    private final AdAccountService accountService;
    private final AdCampaignRepository campaignRepository;
    private final TransactionTemplate tx;
    private final int nightStart;
    private final int nightEnd;

    public AgentTeamNightGuard(AgentTeamProperties properties, AdAccountService accountService,
            AdCampaignRepository campaignRepository, PlatformTransactionManager transactionManager,
            @Value("${app.agent-team.night-start:0}") int nightStart, @Value("${app.agent-team.night-end:7}") int nightEnd) {
        this.properties = properties;
        this.accountService = accountService;
        this.campaignRepository = campaignRepository;
        this.tx = new TransactionTemplate(transactionManager);
        this.nightStart = nightStart;
        this.nightEnd = nightEnd;
    }

    @Scheduled(cron = "${app.agent-team.night-cron:0 */10 * * * *}", zone = "Asia/Seoul")
    public void guard() {
        boolean night = isNight(LocalTime.now(ZoneId.of("Asia/Seoul")).getHour(), nightStart, nightEnd);
        for (Long accountId : properties.accountIds()) {
            SystemTask.runFor(accountId, () -> {
                try {
                    apply(accountId, night);
                } catch (Exception e) {
                    log.error("새벽 차단 실패: 계정 {}", accountId, e);
                }
            });
        }
    }

    static boolean isNight(int hour, int start, int end) {
        return start <= end ? hour >= start && hour < end : hour >= start || hour < end;
    }

    void apply(Long accountId, boolean night) {
        AccountScope scope = accountService.scope(accountId);
        var campaigns = campaignRepository.findByAdAccountIdOrderByNameAsc(scope.id()).stream()
                .filter(c -> night ? c.isNightOff() && !c.isNightPaused() : c.isNightPaused())
                .toList();
        if (campaigns.isEmpty()) {
            return;
        }
        Map<String, NccCampaign> live = scope.client().listCampaigns().stream()
                .collect(Collectors.toMap(NccCampaign::nccCampaignId, Function.identity(), (a, b) -> a));
        for (AdCampaign c : campaigns) {
            NccCampaign now = live.get(c.getNccCampaignId());
            if (now == null) {
                continue;
            }
            if (night) {
                if (Boolean.TRUE.equals(now.userLock())) {
                    continue; // 사람이 이미 꺼 둠 — 건드리지 않는다
                }
                scope.client().setCampaignPaused(c.getNccCampaignId(), true);
                mark(scope.id(), c.getNccCampaignId(), true);
                log.info("새벽 차단: {} 끔", c.getName());
            } else {
                scope.client().setCampaignPaused(c.getNccCampaignId(), false);
                mark(scope.id(), c.getNccCampaignId(), false);
                log.info("새벽 차단 해제: {} 켬", c.getName());
            }
        }
    }

    private void mark(Long accountId, String campaignId, boolean paused) {
        tx.executeWithoutResult(s -> campaignRepository.findByAdAccountIdAndNccCampaignId(accountId, campaignId)
                .ifPresent(c -> c.markNightPaused(paused)));
    }
}
