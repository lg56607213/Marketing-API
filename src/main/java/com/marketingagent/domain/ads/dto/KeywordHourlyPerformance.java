package com.marketingagent.domain.ads.dto;

import java.util.List;

/**
 * 키워드 하나의 기간 합계와 0~23시 분포.
 * hourly* 목록은 항상 24칸이며 n번째 칸이 n시다.
 *
 * @param status ELIGIBLE, PAUSED 등 네이버 상태. 동기화된 키워드 목록에 없으면(지워진 키워드) DELETED.
 * @param bidAmt 실제 적용되는 입찰가. 그룹 입찰가를 쓰는 키워드는 그룹 입찰가.
 */
public record KeywordHourlyPerformance(
        String nccKeywordId,
        String keyword,
        String nccCampaignId,
        String campaignName,
        String adgroupName,
        String status,
        Long bidAmt,
        long impCnt,
        long clkCnt,
        long salesAmt,
        long convCnt,
        List<Long> hourlyImp,
        List<Long> hourlyClk,
        List<Long> hourlyCost,
        List<Long> hourlyConv
) {}
