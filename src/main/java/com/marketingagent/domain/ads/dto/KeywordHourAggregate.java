package com.marketingagent.domain.ads.dto;

/** JPQL 집계 결과: 키워드·시간대·기기별 성과 합계. */
public record KeywordHourAggregate(
        String nccKeywordId,
        String nccCampaignId,
        Integer hour,
        String device,
        Long impCnt,
        Long clkCnt,
        Long salesAmt
) {}
