package com.marketingagent.domain.ads.control;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.marketingagent.common.exception.BadRequestException;
import com.marketingagent.domain.ads.AdCampaign;
import com.marketingagent.domain.ads.AdCampaignRepository;
import com.marketingagent.domain.ads.account.AccountScope;
import com.marketingagent.domain.ads.account.AdAccountService;
import com.marketingagent.domain.ads.autopilot.AutopilotService;
import com.marketingagent.domain.ads.control.AdControlDtos.KeywordBid;
import com.marketingagent.domain.ads.control.AdControlDtos.NewAdgroup;
import com.marketingagent.domain.ads.control.AdControlDtos.TextAd;
import com.marketingagent.integration.naver.SearchAdClient;
import com.marketingagent.integration.naver.dto.NccAdgroup;
import com.marketingagent.integration.naver.dto.NccCampaign;
import com.marketingagent.integration.naver.dto.NccKeyword;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.transaction.PlatformTransactionManager;

class AdControlServiceTest {

    private final SearchAdClient client = mock(SearchAdClient.class);
    private final AdCampaignRepository campaigns = mock(AdCampaignRepository.class);
    private final AutopilotService autopilot = mock(AutopilotService.class);
    private AdControlService service;

    @BeforeEach
    void setUp() {
        AdAccountService accounts = mock(AdAccountService.class);
        AccountScope scope = mock(AccountScope.class);
        when(scope.id()).thenReturn(2L);
        when(scope.client()).thenReturn(client);
        when(accounts.scope(2L)).thenReturn(scope);
        when(client.listCampaigns()).thenReturn(List.of(
                new NccCampaign("cmp-my", "Mytruck", "WEB_SITE", "ELIGIBLE", 24000L, false)));
        when(client.listAdgroups("cmp-my")).thenReturn(List.of(
                new NccAdgroup("grp-old", "cmp-my", "즉시출고 포터", "ELIGIBLE", 500L, 0L, false)));
        when(client.listBusinessChannels()).thenReturn(List.of(
                new SearchAdClient.BusinessChannel("ch-1", "SITE", "마이트럭", "https://www.mytruck.kr", "ELIGIBLE")));
        when(client.createAdgroup(any(), any(), any(), anyLong())).thenReturn(
                new NccAdgroup("grp-new", "cmp-my", "리스 시험", "PAUSED", 3900L, 0L, false));
        when(client.createKeywords(any(), any())).thenReturn(List.of(
                new NccKeyword("kwd-1", "grp-new", "트럭리스", "ELIGIBLE", 5000L, false, false)));
        service = new AdControlService(accounts, campaigns, autopilot, mock(PlatformTransactionManager.class));
    }

    private static NewAdgroup request(String landing, long bid, String headline) {
        return new NewAdgroup("cmp-my", "리스 시험", "https://mytruck.kr", landing, 3900,
                List.of(new KeywordBid("트럭 리스", bid)), List.of(new TextAd(headline, "여러 금융사 조건 비교")),
                List.of("중고", "중고"));
    }

    @Test
    void 사람이_끈_캠페인은_새벽_차단_표시를_지워_아침에_다시_켜지지_않는다() {
        AdCampaign saved = new AdCampaign(2L, "cmp-my", "Mytruck", "WEB_SITE", "ELIGIBLE", 24000L);
        saved.markNightPaused(true);
        when(campaigns.findByAdAccountIdAndNccCampaignId(2L, "cmp-my")).thenReturn(Optional.of(saved));

        service.setCampaignPaused(2L, "cmp-my", true);

        verify(client).setCampaignPaused("cmp-my", true);
        assertThat(saved.isNightPaused()).isFalse();
    }

    @Test
    void 새_그룹은_먼저_끄고_나서_키워드와_소재를_넣는다() {
        var result = service.createAdgroup(2L, request("https://mytruck.kr/?utm_source=naver", 5000, "트럭 리스 비교"));

        InOrder order = inOrder(client);
        order.verify(client).createAdgroup("cmp-my", "리스 시험", "ch-1", 3900);
        order.verify(client).setAdgroupPaused("grp-new", true);
        order.verify(client).createTextAd("grp-new", "트럭 리스 비교", "여러 금융사 조건 비교",
                "https://mytruck.kr/?utm_source=naver");
        order.verify(client).createKeywords("grp-new", List.of(new SearchAdClient.NewKeyword("트럭리스", 5000L)));
        verify(client, never()).setAdgroupPaused("grp-new", false);
        assertThat(result.failures()).isEmpty();
        assertThat(result.keywordsAdded()).isEqualTo(1);
        assertThat(result.restrictedAdded()).isEqualTo(1);
    }

    @Test
    void 그룹을_끄지_못하면_키워드와_소재를_넣지_않는다() {
        doThrow(new BadRequestException("거절")).when(client).setAdgroupPaused("grp-new", true);

        assertThatThrownBy(() -> service.createAdgroup(2L, request("https://mytruck.kr/", 5000, "트럭 리스 비교")))
                .isInstanceOf(BadRequestException.class);

        verify(client, never()).createKeywords(any(), any());
        verify(client, never()).createTextAd(any(), any(), any(), any());
    }

    @Test
    void 네이버가_받지_않은_키워드는_실패로_알린다() {
        when(client.createKeywords(any(), any())).thenReturn(List.of());

        var result = service.createAdgroup(2L, request("https://mytruck.kr/", 5000, "트럭 리스 비교"));

        assertThat(result.keywordsAdded()).isZero();
        assertThat(result.failures()).containsExactly("키워드 트럭리스");
    }

    @Test
    void 잘못된_값은_네이버를_부르기_전에_막는다() {
        assertThatThrownBy(() -> service.createAdgroup(2L, request("https://other.kr/", 5000, "제목")))
                .hasMessageContaining("도메인");
        assertThatThrownBy(() -> service.createAdgroup(2L, request("https://mytruck.kr/", 5005, "제목")))
                .hasMessageContaining("10원 단위");
        assertThatThrownBy(() -> service.createAdgroup(2L, request("https://mytruck.kr/", 5000, "열다섯 글자를 넘는 아주 긴 제목")))
                .hasMessageContaining("15자");
        assertThatThrownBy(() -> service.setDailyBudget(2L, "cmp-my", 0)).isInstanceOf(BadRequestException.class);
        verify(client, never()).createAdgroup(any(), any(), any(), anyLong());
        verify(client, never()).updateCampaignDailyBudget(anyString(), anyLong());
    }

    @Test
    void 다른_캠페인이나_기록만_하는_상태에서는_바꾸지_않는다() {
        assertThatThrownBy(() -> service.setCampaignPaused(2L, "cmp-x", true)).isInstanceOf(BadRequestException.class);
        assertThatThrownBy(() -> service.setAdgroupPaused(2L, "cmp-my", "grp-x", false))
                .isInstanceOf(BadRequestException.class);
        when(autopilot.recordOnly(2L)).thenReturn(true);
        assertThatThrownBy(() -> service.setCampaignPaused(2L, "cmp-my", true)).hasMessageContaining("기록만");
        verify(client, never()).setCampaignPaused(any(), anyBoolean());
        verify(client, never()).setAdgroupPaused(any(), eq(false));
    }
}
