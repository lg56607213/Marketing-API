package com.marketingagent.domain.ads.dto;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 키워드 하나의 기간 상세: 날짜별 노출·클릭·광고비·전환과, 그 기간에 바뀐 입찰가.
 * 날짜별 행은 기간 안의 모든 날을 0 으로 채워 돌려준다.
 */
public record KeywordDailyDetail(
        String nccKeywordId,
        String keyword,
        Long currentBid,
        List<Day> days,
        List<BidChange> bidChanges
) {
    public record Day(LocalDate date, long impCnt, long clkCnt, long salesAmt, long convCnt) {}

    /** source: 자동 운영(실시간 입찰) / 입찰 추천 승인 */
    public record BidChange(LocalDateTime at, String source, Long before, Long after, String reason) {}
}
