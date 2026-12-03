package com.marketingagent.domain.ads.dto;

import java.time.LocalDate;

/** JPQL 집계 결과: 키워드 하나의 날짜별 성과 합계(모든 기기·시간대). */
public record KeywordDayAggregate(LocalDate statDate, Long impCnt, Long clkCnt, Long salesAmt) {}
