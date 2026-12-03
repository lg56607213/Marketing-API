package com.marketingagent.domain.ads;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketingagent.common.exception.BadRequestException;
import com.marketingagent.domain.ads.account.AdAccountService;
import com.marketingagent.domain.ads.autopilot.AutopilotRun;
import com.marketingagent.domain.ads.autopilot.AutopilotRunRepository;
import com.marketingagent.domain.ads.autopilot.AutopilotService;
import com.marketingagent.domain.ads.dto.KeywordDailyDetail;
import com.marketingagent.domain.ads.dto.KeywordDayAggregate;
import com.marketingagent.domain.ads.dto.KeywordDayConversionAggregate;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 키워드 하나를 눌렀을 때 보여 줄 기간 상세.
 * 날짜별 실적은 시간대별 리포트(keyword_stat_hourly)를 날짜로 묶고,
 * 입찰가 변경은 자동 운영 실행 기록과 입찰 추천 승인 기록에서 모은다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class KeywordDailyService {

    private static final String SOURCE_AUTOPILOT = "자동 운영";
    private static final String SOURCE_APPROVED = "입찰 추천 승인";

    private final AdAccountService accountService;
    private final AdKeywordRepository keywordRepository;
    private final AdGroupRepository adGroupRepository;
    private final KeywordStatHourlyRepository hourlyRepository;
    private final KeywordConversionHourlyRepository conversionRepository;
    private final AutopilotRunRepository runRepository;
    private final BidRecommendationRepository bidRecommendationRepository;
    private final ObjectMapper objectMapper;

    public KeywordDailyDetail detail(Long accountId, String nccKeywordId, LocalDate since, LocalDate until) {
        if (nccKeywordId == null || nccKeywordId.isBlank()) {
            throw new BadRequestException("키워드를 지정해 주세요.");
        }
        Long account = accountService.require(accountId).getId();
        Optional<AdKeyword> keyword = keywordRepository.findByAdAccountIdAndNccKeywordId(account, nccKeywordId);

        Map<LocalDate, long[]> byDay = new HashMap<>();
        for (KeywordDayAggregate row : hourlyRepository.aggregateDailyForKeyword(account, nccKeywordId, since, until)) {
            long[] d = byDay.computeIfAbsent(row.statDate(), k -> new long[4]);
            d[0] += nz(row.impCnt());
            d[1] += nz(row.clkCnt());
            d[2] += nz(row.salesAmt());
        }
        for (KeywordDayConversionAggregate row : conversionRepository.aggregateDailyForKeyword(account, nccKeywordId, since, until)) {
            byDay.computeIfAbsent(row.statDate(), k -> new long[4])[3] += nz(row.convCnt());
        }
        List<KeywordDailyDetail.Day> days = new ArrayList<>();
        for (LocalDate d = since; !d.isAfter(until); d = d.plusDays(1)) {
            long[] v = byDay.getOrDefault(d, new long[4]);
            days.add(new KeywordDailyDetail.Day(d, v[0], v[1], v[2], v[3]));
        }

        String text = keyword.map(AdKeyword::getKeyword).orElse(null);
        List<KeywordDailyDetail.BidChange> changes = new ArrayList<>();
        if (text != null) {
            changes.addAll(autopilotChanges(account, text, since, until));
        }
        bidRecommendationRepository.findByAdAccountIdAndNccKeywordIdAndStatusAndDecidedAtBetweenOrderByDecidedAtAsc(
                        account, nccKeywordId, BidStatus.APPLIED, since.atStartOfDay(), until.plusDays(1).atStartOfDay())
                .forEach(r -> changes.add(new KeywordDailyDetail.BidChange(r.getDecidedAt(), SOURCE_APPROVED,
                        r.getCurrentBid(), r.getAppliedBid() != null ? r.getAppliedBid() : r.getRecommendedBid(),
                        r.getReason())));
        changes.sort(Comparator.comparing(KeywordDailyDetail.BidChange::at,
                Comparator.nullsLast(Comparator.naturalOrder())));

        return new KeywordDailyDetail(nccKeywordId, text, keyword.map(this::effectiveBid).orElse(null), days, changes);
    }

    /** 자동 운영이 실제로 반영한 입찰가 변경. 실행 기록에는 키워드 이름만 있으므로 이름으로 찾는다. */
    private List<KeywordDailyDetail.BidChange> autopilotChanges(Long account, String keyword, LocalDate since, LocalDate until) {
        List<KeywordDailyDetail.BidChange> result = new ArrayList<>();
        for (AutopilotRun run : runRepository.findByAdAccountIdAndPreviewFalseAndDryRunFalseAndRunDateBetweenOrderByIdAsc(
                account, since, until)) {
            if (run.getContentJson() == null) {
                continue;
            }
            JsonNode actions;
            try {
                actions = objectMapper.readTree(run.getContentJson()).path("actions");
            } catch (Exception e) {
                log.debug("자동 운영 기록을 읽지 못했습니다: runId={}", run.getId());
                continue;
            }
            for (JsonNode a : actions) {
                if (!keyword.equals(a.path("target").asText())
                        || !AutopilotService.STATUS_APPLIED.equals(a.path("status").asText())) {
                    continue;
                }
                Long before = won(a.path("before").asText(null));
                Long after = won(a.path("after").asText(null));
                if (before == null || after == null || before.equals(after)) {
                    continue; // 입찰가 변경이 아닌 조치(중지·추가 등)
                }
                LocalDateTime at = run.getCreatedAt();
                result.add(new KeywordDailyDetail.BidChange(at, SOURCE_AUTOPILOT, before, after,
                        a.path("reason").asText(null)));
            }
        }
        return result;
    }

    private Long effectiveBid(AdKeyword keyword) {
        if (Boolean.TRUE.equals(keyword.getUseGroupBidAmt())) {
            return adGroupRepository.findByAdAccountIdOrderByNameAsc(keyword.getAdAccountId()).stream()
                    .filter(g -> g.getNccAdgroupId().equals(keyword.getNccAdgroupId()))
                    .map(AdGroup::getBidAmt).findFirst().orElse(keyword.getBidAmt());
        }
        return keyword.getBidAmt();
    }

    /** "3,300원" → 3300. 금액이 아니면 null */
    static Long won(String text) {
        if (text == null || !text.trim().endsWith("원")) {
            return null;
        }
        String digits = text.replaceAll("[^0-9]", "");
        return digits.isEmpty() ? null : Long.parseLong(digits);
    }

    private static long nz(Long v) {
        return v != null ? v : 0L;
    }
}
