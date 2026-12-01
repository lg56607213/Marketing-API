package com.marketingagent.domain.ads.dto;

/** JPQL 집계 결과: 키워드·시간대·기기별 전환수 합계. */
public record KeywordHourConversionAggregate(
        String nccKeywordId,
        Integer hour,
        String device,
        Long convCnt
) {}
