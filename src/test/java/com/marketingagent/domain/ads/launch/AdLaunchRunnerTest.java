package com.marketingagent.domain.ads.launch;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.InputStream;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class AdLaunchRunnerTest {

    @Test
    void 비어_있으면_전부_적용한다() {
        assertThat(AdLaunchRunner.allowedFiles(null)).isEmpty();
        assertThat(AdLaunchRunner.allowedFiles("  ")).isEmpty();
    }

    @Test
    void 적은_파일만_적용한다() {
        assertThat(AdLaunchRunner.allowedFiles(" a.json, b.json ,,"))
                .containsExactlyInAnyOrder("a.json", "b.json");
    }

    @Test
    void 즉시출고_포터_계획은_글자_수와_재개_설정을_지킨다() throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/ads-launch/mytruck-porter-now.json")) {
            LaunchPlan plan = new ObjectMapper().readValue(in, LaunchPlan.class);
            assertThat(plan.campaignName()).isEqualTo("Mytruck");
            assertThat(plan.expired(LocalDate.of(2026, 12, 25))).isFalse();
            assertThat(plan.expired(LocalDate.of(2026, 12, 26))).isTrue();
            assertThat(plan.resumeCampaign()).isTrue();
            assertThat(plan.pauseOtherAdgroups()).isTrue();
            assertThat(plan.saveEconomics()).isFalse();
            assertThat(plan.pruneAds()).isTrue();
            assertThat(plan.ads()).hasSizeLessThanOrEqualTo(5);
            assertThat(plan.ads()).isNotEmpty().allSatisfy(ad -> {
                assertThat(ad.headline().length()).isLessThanOrEqualTo(15);
                assertThat(ad.description().length()).isLessThanOrEqualTo(45);
                assertThat(ad.headline() + ad.description()).doesNotContain("·");
            });
        }
    }

    @Test
    void 예전_계획은_새_항목이_없어도_읽힌다() throws Exception {
        try (InputStream in = getClass().getResourceAsStream("/ads-launch/mytruck-lowcredit.json")) {
            LaunchPlan plan = new ObjectMapper().readValue(in, LaunchPlan.class);
            assertThat(plan.resumeCampaign()).isNull();
            assertThat(plan.pauseOtherAdgroups()).isNull();
        }
    }
}
