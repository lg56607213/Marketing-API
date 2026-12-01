package com.marketingagent.domain.ads;

import com.marketingagent.common.exception.BadRequestException;
import com.marketingagent.domain.ads.dto.HourOfDayPerformance;
import com.marketingagent.domain.ads.dto.HourlyAggregate;
import com.marketingagent.domain.ads.dto.HourlyConversionAggregate;
import com.marketingagent.domain.ads.dto.KeywordConversionAggregate;
import com.marketingagent.domain.ads.dto.KeywordConversionPerformance;
import com.marketingagent.domain.ads.dto.KeywordCostAggregate;
import com.marketingagent.domain.ads.dto.KeywordHourAggregate;
import com.marketingagent.domain.ads.dto.KeywordHourConversionAggregate;
import com.marketingagent.domain.ads.dto.KeywordHourlyPerformance;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.marketingagent.domain.ads.account.AdAccountService;

/**
 * 적재된 시간대별 성과와 전환을 묶어 비용 대비 성과를 계산한다.
 * 비율 지표는 모두 합계에서 다시 계산한다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ReportAnalyticsService {

    private final AdAccountService accountService;
    private final KeywordStatHourlyRepository hourlyRepository;
    private final KeywordConversionHourlyRepository conversionRepository;
    private final AdKeywordRepository keywordRepository;
    private final AdCampaignRepository campaignRepository;
    private final AdGroupRepository adGroupRepository;

    /**
     * 하루 중 시간대별 성과. 항상 0~23시 24줄을 돌려준다.
     *
     * @param device P, M 또는 null(전체)
     */
    public List<HourOfDayPerformance> hourOfDay(Long accountId, LocalDate since, LocalDate until, String device) {
        Long account = accountService.require(accountId).getId();
        List<HourlyAggregate> stats = hourlyRepository.aggregateByHour(account, since, until);
        if (stats.isEmpty()) {
            throw new BadRequestException("적재된 시간대별 성과가 없습니다. 먼저 리포트 동기화를 실행하세요.");
        }

        long[][] sums = new long[24][6];
        for (HourlyAggregate row : stats) {
            if (!matches(device, row.device()) || !validHour(row.hour())) {
                continue;
            }
            long[] sum = sums[row.hour()];
            sum[0] += nz(row.impCnt());
            sum[1] += nz(row.clkCnt());
            sum[2] += nz(row.salesAmt());
            sum[3] += nz(row.rnkSum());
        }
        for (HourlyConversionAggregate row : conversionRepository.aggregateByHour(account, since, until)) {
            if (!matches(device, row.device()) || !validHour(row.hour())) {
                continue;
            }
            long[] sum = sums[row.hour()];
            sum[4] += nz(row.convCnt());
            sum[5] += nz(row.convAmt());
        }

        List<HourOfDayPerformance> result = new ArrayList<>(24);
        for (int hour = 0; hour < 24; hour++) {
            long[] s = sums[hour];
            result.add(new HourOfDayPerformance(hour, s[0], s[1], s[2],
                    ratio(s[1] * 100.0, s[0]), ratio(s[2], s[1]), ratio(s[3], s[0]),
                    s[4], s[5], ratio(s[2], s[4]), ratio(s[5] * 100.0, s[2])));
        }
        return result;
    }

    /** 키워드별 비용 대비 전환 성과. 광고비 내림차순. */
    public List<KeywordConversionPerformance> keywordConversions(Long accountId, LocalDate since, LocalDate until) {
        Long account = accountService.require(accountId).getId();
        List<KeywordCostAggregate> costs = hourlyRepository.aggregateByKeyword(account, since, until);
        if (costs.isEmpty()) {
            throw new BadRequestException("적재된 시간대별 성과가 없습니다. 먼저 리포트 동기화를 실행하세요.");
        }

        // [전체 전환수, 직접전환수, 구매 전환수, 전환매출액]
        Map<String, long[]> conversions = new HashMap<>();
        for (KeywordConversionAggregate row : conversionRepository.aggregateByKeyword(account, since, until)) {
            long[] sum = conversions.computeIfAbsent(row.nccKeywordId(), k -> new long[4]);
            long count = nz(row.convCnt());
            sum[0] += count;
            if (row.convMethod() != null && row.convMethod() == KeywordConversionHourly.METHOD_DIRECT) {
                sum[1] += count;
            }
            if (KeywordConversionHourly.TYPE_PURCHASE.equals(row.convType())) {
                sum[2] += count;
            }
            sum[3] += nz(row.convAmt());
        }

        Map<String, String> names = keywordRepository.findByAdAccountId(account).stream()
                .collect(Collectors.toMap(AdKeyword::getNccKeywordId, AdKeyword::getKeyword, (a, b) -> a));

        return costs.stream()
                .map(cost -> {
                    long[] conv = conversions.getOrDefault(cost.nccKeywordId(), new long[4]);
                    long salesAmt = nz(cost.salesAmt());
                    return new KeywordConversionPerformance(
                            cost.nccKeywordId(), names.get(cost.nccKeywordId()),
                            nz(cost.impCnt()), nz(cost.clkCnt()), salesAmt,
                            conv[0], conv[1], conv[2], conv[3],
                            ratio(salesAmt, conv[0]), ratio(conv[3] * 100.0, salesAmt));
                })
                .sorted(Comparator.comparingLong(KeywordConversionPerformance::salesAmt).reversed())
                .toList();
    }

    /**
     * 키워드별 0~23시 유입 분포. 성과가 없어도 등록된 키워드는 모두 0으로 돌려준다.
     * 캠페인 이름 → 클릭 → 노출 순으로 정렬한다.
     *
     * @param campaignId null 이면 계정 전체
     * @param device     P, M 또는 null(전체)
     */
    public List<KeywordHourlyPerformance> keywordHourly(Long accountId, String campaignId,
            LocalDate since, LocalDate until, String device) {
        Long account = accountService.require(accountId).getId();
        AdScope scope = AdScope.load(account, campaignRepository, adGroupRepository, keywordRepository);

        // [노출, 클릭, 광고비, 전환][시]
        Map<String, long[][]> sums = new HashMap<>();
        Map<String, String> statCampaign = new HashMap<>();
        for (KeywordHourAggregate row : hourlyRepository.aggregateByKeywordAndHour(account, since, until)) {
            if (!matches(device, row.device()) || !validHour(row.hour()) || row.nccKeywordId() == null) {
                continue;
            }
            statCampaign.putIfAbsent(row.nccKeywordId(), row.nccCampaignId());
            long[][] s = sums.computeIfAbsent(row.nccKeywordId(), k -> new long[4][24]);
            s[0][row.hour()] += nz(row.impCnt());
            s[1][row.hour()] += nz(row.clkCnt());
            s[2][row.hour()] += nz(row.salesAmt());
        }
        for (KeywordHourConversionAggregate row : conversionRepository.aggregateByKeywordAndHour(account, since, until)) {
            if (!matches(device, row.device()) || !validHour(row.hour()) || row.nccKeywordId() == null) {
                continue;
            }
            sums.computeIfAbsent(row.nccKeywordId(), k -> new long[4][24])[3][row.hour()] += nz(row.convCnt());
        }

        List<KeywordHourlyPerformance> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (AdKeyword keyword : scope.keywords()) {
            String id = keyword.getNccKeywordId();
            seen.add(id);
            String campaign = scope.campaignIdOf(id);
            if (campaignId != null && !campaignId.equals(campaign)) {
                continue;
            }
            AdGroup group = scope.adgroupOf(keyword);
            Long bid = Boolean.TRUE.equals(keyword.getUseGroupBidAmt()) && group != null
                    ? group.getBidAmt() : keyword.getBidAmt();
            result.add(toHourly(id, keyword.getKeyword(), campaign, scope.campaignName(campaign),
                    group == null ? null : group.getName(), keyword.getStatus(), bid, sums.get(id)));
        }
        // 지금은 목록에 없지만(지워진 키워드) 기간 안에 성과가 있던 것
        for (Map.Entry<String, long[][]> entry : sums.entrySet()) {
            String id = entry.getKey();
            String campaign = statCampaign.get(id);
            if (seen.contains(id) || (campaignId != null && !campaignId.equals(campaign))) {
                continue;
            }
            result.add(toHourly(id, null, campaign, scope.campaignName(campaign), null, "DELETED", null, entry.getValue()));
        }

        result.sort(Comparator
                .comparing((KeywordHourlyPerformance k) -> k.campaignName() == null ? "￿" : k.campaignName())
                .thenComparing(Comparator.comparingLong(KeywordHourlyPerformance::clkCnt).reversed())
                .thenComparing(Comparator.comparingLong(KeywordHourlyPerformance::impCnt).reversed()));
        return result;
    }

    private KeywordHourlyPerformance toHourly(String id, String keyword, String campaignId, String campaignName,
            String adgroupName, String status, Long bid, long[][] s) {
        long[][] v = s != null ? s : new long[4][24];
        return new KeywordHourlyPerformance(id, keyword, campaignId, campaignName, adgroupName, status, bid,
                sum(v[0]), sum(v[1]), sum(v[2]), sum(v[3]),
                boxed(v[0]), boxed(v[1]), boxed(v[2]), boxed(v[3]));
    }

    private long sum(long[] values) {
        return Arrays.stream(values).sum();
    }

    private List<Long> boxed(long[] values) {
        return Arrays.stream(values).boxed().toList();
    }

    private boolean matches(String wanted, String actual) {
        return wanted == null || wanted.isBlank() || wanted.equalsIgnoreCase(actual);
    }

    private boolean validHour(Integer hour) {
        return hour != null && hour >= 0 && hour <= 23;
    }

    private double ratio(double numerator, long denominator) {
        return denominator == 0 ? 0.0 : Math.round(numerator / denominator * 100.0) / 100.0;
    }

    private long nz(Long value) {
        return value != null ? value : 0L;
    }
}
