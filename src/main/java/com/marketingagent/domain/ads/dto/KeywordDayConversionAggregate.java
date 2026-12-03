package com.marketingagent.domain.ads.dto;

import java.time.LocalDate;

/** JPQL 집계 결과: 키워드 하나의 날짜별 전환 합계. */
public record KeywordDayConversionAggregate(LocalDate statDate, Long convCnt) {}
