package com.marketingagent.domain.ads;

import static org.assertj.core.api.Assertions.assertThat;

import com.marketingagent.domain.ads.dto.KeywordHourlyPerformance;
import com.marketingagent.support.TestAccounts;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/** 키워드 x 시간대 유입 집계. Stub 클라이언트로 적재한 뒤 합계가 원본과 맞는지 본다. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:keywordhourly;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "naver.searchad.provider=stub"
})
class KeywordHourlyAnalyticsTest {

    private static final long OWNER = 7101L;

    @Autowired
    private TestAccounts accounts;
    @Autowired
    private AdSyncService adSyncService;
    @Autowired
    private ReportSyncService reportSyncService;
    @Autowired
    private ReportAnalyticsService analyticsService;
    @Autowired
    private KeywordStatHourlyRepository hourlyRepository;
    @Autowired
    private KeywordConversionHourlyRepository conversionRepository;
    @Autowired
    private AdKeywordRepository keywordRepository;
    @Autowired
    private AdCampaignRepository campaignRepository;
    @Autowired
    private KeywordDailyService keywordDailyService;

    @Test
    void everyKeywordGets24HoursAndTotalsMatchRawRows() {
        accounts.runAs(OWNER, acc -> {
            adSyncService.sync(acc, 1);
            reportSyncService.sync(acc, 2);
            LocalDate until = LocalDate.now().minusDays(1);
            LocalDate since = until.minusDays(1);

            List<KeywordHourlyPerformance> rows = analyticsService.keywordHourly(acc, null, since, until, null);

            // 등록 키워드는 성과 유무와 상관없이 모두 나온다
            assertThat(rows).extracting(KeywordHourlyPerformance::nccKeywordId)
                    .containsAll(keywordRepository.findByAdAccountId(acc).stream()
                            .map(AdKeyword::getNccKeywordId).toList());
            assertThat(rows).allSatisfy(r -> {
                assertThat(r.hourlyClk()).hasSize(24);
                assertThat(r.hourlyImp()).hasSize(24);
                assertThat(r.hourlyClk().stream().mapToLong(Long::longValue).sum()).isEqualTo(r.clkCnt());
            });

            long rawClk = hourlyRepository.findAll().stream()
                    .filter(s -> s.getAdAccountId().equals(acc)).mapToLong(KeywordStatHourly::getClkCnt).sum();
            long rawConv = conversionRepository.findAll().stream()
                    .filter(s -> s.getAdAccountId().equals(acc)).mapToLong(KeywordConversionHourly::getConvCnt).sum();
            assertThat(rows.stream().mapToLong(KeywordHourlyPerformance::clkCnt).sum()).isEqualTo(rawClk);
            assertThat(rows.stream().mapToLong(KeywordHourlyPerformance::convCnt).sum()).isEqualTo(rawConv);

            // 기기 필터: PC + 모바일 = 전체
            long pc = analyticsService.keywordHourly(acc, null, since, until, "P").stream()
                    .mapToLong(KeywordHourlyPerformance::impCnt).sum();
            long mobile = analyticsService.keywordHourly(acc, null, since, until, "M").stream()
                    .mapToLong(KeywordHourlyPerformance::impCnt).sum();
            assertThat(pc + mobile).isEqualTo(rows.stream().mapToLong(KeywordHourlyPerformance::impCnt).sum());

            // 캠페인 필터: 그 캠페인 키워드만
            String campaignId = campaignRepository.findByAdAccountIdOrderByNameAsc(acc).get(0).getNccCampaignId();
            assertThat(analyticsService.keywordHourly(acc, campaignId, since, until, null))
                    .isNotEmpty()
                    .allSatisfy(r -> assertThat(r.nccCampaignId()).isEqualTo(campaignId));
        });
    }

    @Test
    void returnsZeroFilledKeywordsWhenNoStatsYet() {
        accounts.runAs(OWNER + 1, acc -> {
            adSyncService.sync(acc, 1);
            LocalDate day = LocalDate.now().minusDays(1);

            List<KeywordHourlyPerformance> rows = analyticsService.keywordHourly(acc, null, day, day, null);

            assertThat(rows).isNotEmpty().allSatisfy(r -> {
                assertThat(r.clkCnt()).isZero();
                assertThat(r.hourlyClk()).hasSize(24).containsOnly(0L);
            });
        });
    }

    @Test
    void keywordDailyFillsEveryDayAndMatchesPeriodTotals() {
        accounts.runAs(OWNER + 2, acc -> {
            adSyncService.sync(acc, 1);
            reportSyncService.sync(acc, 3);
            LocalDate until = LocalDate.now().minusDays(1);
            LocalDate since = until.minusDays(4); // 5일, 그중 일부는 데이터 없음

            KeywordHourlyPerformance top = analyticsService.keywordHourly(acc, null, since, until, null).stream()
                    .max(java.util.Comparator.comparingLong(KeywordHourlyPerformance::clkCnt)).orElseThrow();
            com.marketingagent.domain.ads.dto.KeywordDailyDetail detail =
                    keywordDailyService.detail(acc, top.nccKeywordId(), since, until);

            assertThat(detail.keyword()).isEqualTo(top.keyword());
            assertThat(detail.currentBid()).isEqualTo(top.bidAmt());
            assertThat(detail.days()).hasSize(5);
            assertThat(detail.days().get(0).date()).isEqualTo(since);
            assertThat(detail.days().stream().mapToLong(d -> d.clkCnt()).sum()).isEqualTo(top.clkCnt());
            assertThat(detail.days().stream().mapToLong(d -> d.salesAmt()).sum()).isEqualTo(top.salesAmt());
            assertThat(detail.days().stream().mapToLong(d -> d.convCnt()).sum()).isEqualTo(top.convCnt());
        });
    }

    @Test
    void parsesWonAmountsFromAutopilotActions() {
        assertThat(KeywordDailyService.won("3,300원")).isEqualTo(3300L);
        assertThat(KeywordDailyService.won("중지")).isNull();
        assertThat(KeywordDailyService.won(null)).isNull();
    }
}
