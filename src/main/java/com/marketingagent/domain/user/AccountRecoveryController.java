package com.marketingagent.domain.user;

import com.marketingagent.common.ApiResponse;
import com.marketingagent.domain.user.dto.RecoveryDtos.FindIdRequest;
import com.marketingagent.domain.user.dto.RecoveryDtos.MessageResponse;
import com.marketingagent.domain.user.dto.RecoveryDtos.RecoveryEmailResponse;
import com.marketingagent.domain.user.dto.RecoveryDtos.RecoveryEmailUpdate;
import com.marketingagent.domain.user.dto.RecoveryDtos.ResetConfirm;
import com.marketingagent.domain.user.dto.RecoveryDtos.ResetRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@Tag(name = "Account recovery", description = "아이디·비밀번호 찾기, 복구 이메일")
public class AccountRecoveryController {

    private final AccountRecoveryService service;

    @Operation(summary = "아이디 찾기 (복구 이메일로 안내)")
    @PostMapping("/api/auth/find-id")
    public ApiResponse<MessageResponse> findId(@Valid @RequestBody FindIdRequest req) {
        return ApiResponse.ok(new MessageResponse(service.findId(req.recoveryEmail())));
    }

    @Operation(summary = "비밀번호 찾기: 인증번호 받기")
    @PostMapping("/api/auth/password-reset/request")
    public ApiResponse<MessageResponse> requestReset(@Valid @RequestBody ResetRequest req) {
        return ApiResponse.ok(new MessageResponse(service.requestReset(req.email(), req.recoveryEmail())));
    }

    @Operation(summary = "비밀번호 찾기: 인증번호 확인 후 새 비밀번호 설정")
    @PostMapping("/api/auth/password-reset/confirm")
    public ApiResponse<MessageResponse> confirmReset(@Valid @RequestBody ResetConfirm req) {
        return ApiResponse.ok(new MessageResponse(service.confirmReset(req.email(), req.code(), req.newPassword())));
    }

    @Operation(summary = "내 복구 이메일")
    @GetMapping("/api/me/recovery-email")
    public ApiResponse<RecoveryEmailResponse> myRecoveryEmail() {
        return ApiResponse.ok(new RecoveryEmailResponse(service.myRecoveryEmail()));
    }

    @Operation(summary = "내 복구 이메일 등록·변경")
    @PutMapping("/api/me/recovery-email")
    public ApiResponse<RecoveryEmailResponse> updateMyRecoveryEmail(@Valid @RequestBody RecoveryEmailUpdate req) {
        return ApiResponse.ok(new RecoveryEmailResponse(service.updateMyRecoveryEmail(req.currentPassword(), req.recoveryEmail())));
    }
}
