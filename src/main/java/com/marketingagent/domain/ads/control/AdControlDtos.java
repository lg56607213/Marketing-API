package com.marketingagent.domain.ads.control;

import java.util.List;

/** 광고 켜고 끄기 화면이 주고받는 값. */
public final class AdControlDtos {

    private AdControlDtos() {
    }

    /** @param bizmoney 남은 광고비. 조회할 수 없으면 -1 */
    public record Overview(long bizmoney, boolean recordOnly, List<CampaignView> campaigns) {}

    /** @param paused 사람이나 프로그램이 꺼 둔 상태(userLock). status 는 예산 소진, 잔액 부족까지 반영한 네이버 상태다 */
    public record CampaignView(String id, String name, boolean paused, String status, long dailyBudget,
                               List<AdgroupView> adgroups) {}

    public record AdgroupView(String id, String name, boolean paused, String status, long bidAmt, int keywords) {}

    /**
     * 새 광고그룹. 켜지 않은 채로 만든다.
     *
     * @param siteUrl    연결할 비즈채널(사이트). 계정에 이미 등록돼 있어야 한다
     * @param landingUrl 광고를 누르면 열릴 주소
     * @param restricted 제외 키워드
     */
    public record NewAdgroup(String campaignId, String name, String siteUrl, String landingUrl, long groupBid,
                             List<KeywordBid> keywords, List<TextAd> ads, List<String> restricted) {}

    public record KeywordBid(String keyword, long bid) {}

    public record TextAd(String headline, String description) {}

    /** @param failures 네이버가 받지 않은 항목. 비어 있으면 모두 들어갔다 */
    public record NewAdgroupResult(String adgroupId, int keywordsAdded, int adsAdded, int restrictedAdded,
                                   List<String> failures) {}
}
