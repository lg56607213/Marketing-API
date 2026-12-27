package com.marketingagent.domain.ads.control;

import com.marketingagent.common.ApiResponse;
import com.marketingagent.domain.ads.control.AdControlDtos.NewAdgroup;
import com.marketingagent.domain.ads.control.AdControlDtos.NewAdgroupResult;
import com.marketingagent.domain.ads.control.AdControlDtos.Overview;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/ads/control")
@RequiredArgsConstructor
@Tag(name = "AdControl", description = "광고 켜고 끄기 (캠페인, 광고그룹, 하루 한도, 새 광고그룹)")
@SecurityRequirement(name = "bearerAuth")
public class AdControlController {

    private final AdControlService service;

    @Operation(summary = "네이버의 지금 상태", description = "저장값이 아니라 네이버에서 바로 읽는다.")
    @GetMapping
    public ResponseEntity<ApiResponse<Overview>> overview(@RequestParam Long accountId) {
        return ResponseEntity.ok(ApiResponse.ok(service.overview(accountId)));
    }

    @Operation(summary = "캠페인 끄기, 켜기")
    @PutMapping("/campaigns/{campaignId}/paused")
    public ResponseEntity<ApiResponse<Void>> campaignPaused(@RequestParam Long accountId,
            @PathVariable String campaignId, @RequestParam boolean paused) {
        service.setCampaignPaused(accountId, campaignId, paused);
        return ResponseEntity.ok(ApiResponse.ok(null));
    }

    @Operation(summary = "캠페인 하루 한도 변경")
    @PutMapping("/campaigns/{campaignId}/daily-budget")
    public ResponseEntity<ApiResponse<Void>> dailyBudget(@RequestParam Long accountId,
            @PathVariable String campaignId, @RequestParam long amount) {
        service.setDailyBudget(accountId, campaignId, amount);
        return ResponseEntity.ok(ApiResponse.ok(null));
    }

    @Operation(summary = "광고그룹 끄기, 켜기")
    @PutMapping("/campaigns/{campaignId}/adgroups/{adgroupId}/paused")
    public ResponseEntity<ApiResponse<Void>> adgroupPaused(@RequestParam Long accountId,
            @PathVariable String campaignId, @PathVariable String adgroupId, @RequestParam boolean paused) {
        service.setAdgroupPaused(accountId, campaignId, adgroupId, paused);
        return ResponseEntity.ok(ApiResponse.ok(null));
    }

    @Operation(summary = "새 광고그룹 만들기", description = "꺼진 상태로 만든다. 키워드 입찰가는 보낸 값 그대로 넣는다.")
    @PostMapping("/adgroups")
    public ResponseEntity<ApiResponse<NewAdgroupResult>> createAdgroup(@RequestParam Long accountId,
            @RequestBody NewAdgroup request) {
        return ResponseEntity.ok(ApiResponse.ok(service.createAdgroup(accountId, request)));
    }
}
