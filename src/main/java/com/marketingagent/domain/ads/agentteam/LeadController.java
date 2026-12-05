package com.marketingagent.domain.ads.agentteam;

import com.marketingagent.domain.ads.AdCampaign;
import com.marketingagent.domain.ads.AdCampaignRepository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * 사이트 신청 폼 문의 수신. 사이트(Cloudflare Worker)가 문의 메일을 보낸 뒤 이 주소로 알려 준다.
 * 사이트와 나눠 가진 토큰(LEAD_INGEST_TOKEN)이 맞아야 받는다. 개인정보는 받지 않는다.
 */
@Slf4j
@RestController
@RequiredArgsConstructor
public class LeadController {

    private final LeadRepository leadRepository;
    private final AdCampaignRepository campaignRepository;
    private final AgentTeamProperties properties;

    public record LeadRequest(String source, String kind, String keyword, String keywordId, String media, String query,
            String device, String path) {}

    @PostMapping("/api/public/leads")
    public ResponseEntity<Map<String, Object>> receive(@RequestHeader(value = "X-Lead-Token", required = false) String token,
            @RequestBody LeadRequest request) {
        if (properties.leadToken().isEmpty() || !AgentTeamController.same(properties.leadToken(), token)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("ok", false));
        }
        String source = cut(request.source(), 40);
        if (source == null) {
            return ResponseEntity.badRequest().body(Map.of("ok", false, "error", "source 가 없습니다."));
        }
        List<AdCampaign> campaigns = campaignRepository.findByLeadSource(source);
        if (campaigns.isEmpty()) {
            log.warn("문의 출처 '{}'에 연결된 캠페인이 없어 버립니다.", source);
            return ResponseEntity.ok(Map.of("ok", false, "error", "연결된 캠페인이 없습니다."));
        }
        AdCampaign c = campaigns.get(0);
        leadRepository.save(new Lead(c.getAdAccountId(), c.getNccCampaignId(), source, cut(request.kind(), 40),
                cut(request.keyword(), 100), cut(request.keywordId(), 50), cut(request.media(), 60), cut(request.query(), 100),
                cut(request.device(), 10), cut(request.path(), 200), LocalDateTime.now()));
        log.info("문의 수신: {} / {} / 키워드 {}", source, request.kind(), request.keyword());
        return ResponseEntity.ok(Map.of("ok", true));
    }

    private static String cut(String v, int max) {
        if (v == null || v.isBlank()) {
            return null;
        }
        String s = v.strip().replaceAll("[\\r\\n\\t]+", " ");
        return s.length() > max ? s.substring(0, max) : s;
    }
}
