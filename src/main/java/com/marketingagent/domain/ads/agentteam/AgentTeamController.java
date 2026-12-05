package com.marketingagent.domain.ads.agentteam;

import com.marketingagent.common.ApiResponse;
import com.marketingagent.common.security.SystemTask;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.RunListItem;
import com.marketingagent.domain.ads.agentteam.AgentTeamDtos.RunResult;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class AgentTeamController {

    private final AgentTeamService service;
    private final AgentTeamProperties properties;

    @GetMapping("/api/agent-team/runs")
    public ApiResponse<List<RunListItem>> runs(@RequestParam Long accountId) {
        return ApiResponse.ok(service.runs(accountId));
    }

    @GetMapping("/api/agent-team/runs/{runId}")
    public ApiResponse<RunResult> detail(@RequestParam Long accountId, @PathVariable Long runId) {
        return ApiResponse.ok(service.detail(accountId, runId));
    }

    /** 화면에서 지금 바로 돌린다. 보고 메일도 보낸다. */
    @PostMapping("/api/agent-team/run")
    public ApiResponse<RunResult> runNow(@RequestParam Long accountId, @RequestParam(defaultValue = "true") boolean mail) {
        return ApiResponse.ok(service.run(accountId, "MANUAL", mail));
    }

    /**
     * 서버 운영자가 로그인 없이 돌리는 길. AGENT_TEAM_TRIGGER_TOKEN 을 아는 사람만 쓸 수 있고, 맡긴 계정만 돈다.
     * 결과 요약만 돌려준다.
     */
    @PostMapping("/api/public/agent-team/run")
    public ResponseEntity<Map<String, Object>> trigger(@RequestHeader(value = "X-Agent-Token", required = false) String token,
            @RequestParam Long accountId, @RequestParam(defaultValue = "true") boolean mail) {
        if (properties.triggerToken().isEmpty() || !same(properties.triggerToken(), token)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("ok", false));
        }
        if (!properties.accountIds().contains(accountId)) {
            return ResponseEntity.badRequest().body(Map.of("ok", false, "error", "에이전트 팀에 맡긴 계정이 아닙니다."));
        }
        RunResult r = SystemTask.callFor(accountId, () -> service.run(accountId, "MANUAL", mail));
        return ResponseEntity.ok(Map.of("ok", true, "id", r.id(), "summary", r.summary(), "mailed", r.mailed(),
                "mailNote", r.mailNote() == null ? "" : r.mailNote(), "actions", r.actions().size()));
    }

    static boolean same(String expected, String given) {
        return given != null && MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8), given.getBytes(StandardCharsets.UTF_8));
    }
}
