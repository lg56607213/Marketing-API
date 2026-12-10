package com.marketingagent.domain.user.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** 아이디·비밀번호 찾기 요청과 복구 이메일 설정. */
public final class RecoveryDtos {

    private RecoveryDtos() {}

    /** 아이디 찾기: 등록한 복구 이메일로 아이디 목록을 보낸다. */
    public record FindIdRequest(@NotBlank @Email String recoveryEmail) {}

    /** 비밀번호 찾기 1단계: 아이디와 복구 이메일이 맞으면 인증번호를 보낸다. */
    public record ResetRequest(@NotBlank @Email String email, @NotBlank @Email String recoveryEmail) {}

    /** 비밀번호 찾기 2단계: 인증번호를 확인하고 새 비밀번호로 바꾼다. */
    public record ResetConfirm(@NotBlank @Email String email,
            @NotBlank @Pattern(regexp = "[0-9]{6}") String code,
            @NotBlank @Size(min = 8) String newPassword) {}

    /** 복구 이메일 등록·변경. 본인 확인을 위해 현재 비밀번호를 받는다. */
    public record RecoveryEmailUpdate(@NotBlank String currentPassword, @Email @Size(max = 255) String recoveryEmail) {}

    public record RecoveryEmailResponse(String recoveryEmail) {}

    public record MessageResponse(String message) {}
}
