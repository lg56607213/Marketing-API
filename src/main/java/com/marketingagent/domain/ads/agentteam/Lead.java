package com.marketingagent.domain.ads.agentteam;

import com.marketingagent.common.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 사이트 신청 폼으로 들어온 문의 한 건. 에이전트 팀이 광고비 대비 성과(전환)를 판단하는 근거다.
 * 이름·전화번호 같은 개인정보는 받지 않고, 어느 캠페인·키워드에서 왔는지만 남긴다.
 */
@Entity
@Getter
@NoArgsConstructor
@Table(name = "leads")
public class Lead extends BaseEntity {

    /** 키워드 값 없이 네이버 광고 클릭 표시(NaPm)만 있을 때 사이트가 보내는 매체 값 */
    static final String AD_MEDIA = "naver_ad";

    @Column(name = "ad_account_id", nullable = false)
    private Long adAccountId;

    @Column(name = "ncc_campaign_id", length = 50)
    private String nccCampaignId;

    /** 사이트 구분값(예: mytruck, onlycartalk) */
    @Column(nullable = false, length = 40)
    private String source;

    /** 폼 종류(예: quote, ray, lowcredit, quick) */
    @Column(length = 40)
    private String kind;

    /** 네이버 자동 추적 URL 의 n_keyword. 광고로 오지 않았으면 비어 있다. */
    @Column(length = 100)
    private String keyword;

    @Column(name = "ncc_keyword_id", length = 50)
    private String nccKeywordId;

    /** n_media(매체) */
    @Column(length = 60)
    private String media;

    /** n_query(실제 검색어) */
    @Column(name = "search_query", length = 100)
    private String searchQuery;

    @Column(length = 10)
    private String device;

    @Column(name = "landing_path", length = 200)
    private String landingPath;

    @Column(name = "received_at", nullable = false)
    private LocalDateTime receivedAt;

    public Lead(Long adAccountId, String nccCampaignId, String source, String kind, String keyword, String nccKeywordId,
            String media, String searchQuery, String device, String landingPath, LocalDateTime receivedAt) {
        this.adAccountId = adAccountId;
        this.nccCampaignId = nccCampaignId;
        this.source = source;
        this.kind = kind;
        this.keyword = keyword;
        this.nccKeywordId = nccKeywordId;
        this.media = media;
        this.searchQuery = searchQuery;
        this.device = device;
        this.landingPath = landingPath;
        this.receivedAt = receivedAt;
    }

    /** 광고 클릭으로 들어온 문의인지(네이버 자동 추적 값이 있거나, 사이트가 네이버 광고 클릭으로 표시했는지) */
    public boolean fromAd() {
        return (nccKeywordId != null && !nccKeywordId.isBlank()) || (keyword != null && !keyword.isBlank())
                || AD_MEDIA.equals(media);
    }
}
