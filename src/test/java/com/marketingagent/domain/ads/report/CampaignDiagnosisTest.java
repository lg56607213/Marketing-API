package com.marketingagent.domain.ads.report;

import static org.assertj.core.api.Assertions.assertThat;

import com.marketingagent.domain.ads.dto.KeywordAggregate;
import com.marketingagent.domain.ads.report.DailyReportService.KeywordLine;
import com.marketingagent.domain.ads.report.DailyReportService.Numbers;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CampaignDiagnosisTest {

    @Test
    void 키워드_실적을_캠페인별로_묶고_모르는_키워드는_기타로_둔다() {
        Map<String, Numbers> m = DailyReportService.groupBy(List.of(
                new KeywordAggregate("k1", 100L, 10L, 30000L, 0L, null),
                new KeywordAggregate("k2", 50L, 5L, 10000L, 1L, null),
                new KeywordAggregate("k3", 7L, 1L, 2000L, null, null)),
                Map.of("k1", "Mytruck", "k2", "Mytruck"));
        assertThat(m.get("Mytruck")).isEqualTo(new Numbers(150, 15, 40000, 1));
        assertThat(m.get("기타")).isEqualTo(new Numbers(7, 1, 2000, 0));
    }

    @Test
    void 클릭이_충분한데_문의가_0이면_경고하고_돈이_몰린_키워드를_짚는다() {
        Numbers last7 = new Numbers(1475, 83, 207809, 0);
        Numbers last30 = new Numbers(3000, 112, 300000, 0);
        List<String> d = DailyReportService.diagnose(last7, last30, null,
                List.of(new KeywordLine("중고화물차", 647, 36, 124641, 0), new KeywordLine("1톤트럭중고", 354, 19, 37810, 0)));
        assertThat(d.get(0)).contains("클릭 112회").contains("0건").contains("2~6건");
        assertThat(d.get(1)).startsWith("확인할 것");
        assertThat(d.get(2)).contains("'중고화물차'").contains("60%");
    }

    @Test
    void 클릭이_적으면_아직_판단이_이르다고_말한다() {
        List<String> d = DailyReportService.diagnose(new Numbers(2666, 19, 78382, 0), new Numbers(2700, 19, 78382, 0),
                500000L, List.of(new KeywordLine("레이렌트", 170, 5, 22088, 0)));
        assertThat(d.get(0)).contains("아직 적습니다");
        assertThat(d).noneMatch(x -> x.contains("한 키워드에 몰렸"));
    }

    @Test
    void 문의가_있으면_손익분기와_비교한다() {
        List<String> ok = DailyReportService.diagnose(new Numbers(100, 10, 50000, 1), new Numbers(400, 40, 200000, 2), 500000L, List.of());
        assertThat(ok.get(0)).contains("1건당 100,000원").contains("손익분기(500,000원) 안");
        List<String> bad = DailyReportService.diagnose(new Numbers(100, 10, 50000, 0), new Numbers(400, 40, 200000, 1), 150000L, List.of());
        assertThat(bad.get(0)).startsWith("⚠️").contains("넘습니다");
    }

    @Test
    void 노출이나_클릭이_없으면_그_이유를_말한다() {
        assertThat(DailyReportService.diagnose(new Numbers(0, 0, 0, 0), new Numbers(0, 0, 0, 0), null, List.of()).get(0))
                .contains("노출이 없습니다");
        assertThat(DailyReportService.diagnose(new Numbers(97, 0, 0, 0), new Numbers(97, 0, 0, 0), null, List.of()).get(0))
                .contains("클릭이 없습니다");
    }
}
