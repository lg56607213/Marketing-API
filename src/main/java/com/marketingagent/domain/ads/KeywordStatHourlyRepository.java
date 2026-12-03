package com.marketingagent.domain.ads;

import com.marketingagent.domain.ads.dto.HourlyAggregate;
import com.marketingagent.domain.ads.dto.KeywordCostAggregate;
import com.marketingagent.domain.ads.dto.KeywordHourAggregate;
import java.time.LocalDate;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface KeywordStatHourlyRepository extends JpaRepository<KeywordStatHourly, Long> {

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from KeywordStatHourly s where s.adAccountId = :accountId and s.statDate = :date")
    int deleteByStatDate(@Param("accountId") Long accountId, @Param("date") LocalDate date);

    long countByAdAccountIdAndStatDate(Long adAccountId, LocalDate statDate);

    @Query("""
            select new com.marketingagent.domain.ads.dto.HourlyAggregate(
                s.statHour, s.device, sum(s.impCnt), sum(s.clkCnt), sum(s.salesAmt), sum(s.rnkSum))
            from KeywordStatHourly s
            where s.adAccountId = :accountId and s.statDate between :since and :until
            group by s.statHour, s.device
            """)
    List<HourlyAggregate> aggregateByHour(@Param("accountId") Long accountId, @Param("since") LocalDate since, @Param("until") LocalDate until);

    @Query("""
            select new com.marketingagent.domain.ads.dto.KeywordCostAggregate(
                s.nccKeywordId, sum(s.impCnt), sum(s.clkCnt), sum(s.salesAmt))
            from KeywordStatHourly s
            where s.adAccountId = :accountId and s.statDate between :since and :until
            group by s.nccKeywordId
            """)
    List<KeywordCostAggregate> aggregateByKeyword(@Param("accountId") Long accountId, @Param("since") LocalDate since, @Param("until") LocalDate until);

    @Query("""
            select new com.marketingagent.domain.ads.dto.KeywordHourAggregate(
                s.nccKeywordId, s.nccCampaignId, s.statHour, s.device, sum(s.impCnt), sum(s.clkCnt), sum(s.salesAmt))
            from KeywordStatHourly s
            where s.adAccountId = :accountId and s.statDate between :since and :until
            group by s.nccKeywordId, s.nccCampaignId, s.statHour, s.device
            """)
    List<KeywordHourAggregate> aggregateByKeywordAndHour(@Param("accountId") Long accountId, @Param("since") LocalDate since, @Param("until") LocalDate until);

    @Query("""
            select new com.marketingagent.domain.ads.dto.KeywordDayAggregate(
                s.statDate, sum(s.impCnt), sum(s.clkCnt), sum(s.salesAmt))
            from KeywordStatHourly s
            where s.adAccountId = :accountId and s.nccKeywordId = :keywordId and s.statDate between :since and :until
            group by s.statDate
            """)
    List<com.marketingagent.domain.ads.dto.KeywordDayAggregate> aggregateDailyForKeyword(@Param("accountId") Long accountId,
            @Param("keywordId") String keywordId, @Param("since") LocalDate since, @Param("until") LocalDate until);

    @Modifying
    @Query("delete from KeywordStatHourly x where x.adAccountId = :accountId")
    void deleteAllByAccount(@Param("accountId") Long accountId);
}
