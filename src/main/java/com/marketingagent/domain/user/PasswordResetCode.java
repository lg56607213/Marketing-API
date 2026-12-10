package com.marketingagent.domain.user;

import com.marketingagent.common.BaseEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** 비밀번호 재설정 인증번호. 번호 자체는 저장하지 않고 SHA-256 값만 둔다. */
@Entity
@Table(name = "password_reset_codes")
@Getter
@NoArgsConstructor
public class PasswordResetCode extends BaseEntity {

    @Column(name = "user_id", nullable = false)
    private Long userId;

    @Column(name = "code_hash", nullable = false, length = 64)
    private String codeHash;

    @Column(name = "expires_at", nullable = false)
    private LocalDateTime expiresAt;

    @Column(nullable = false)
    private boolean used = false;

    @Column(nullable = false)
    private int attempts = 0;

    public PasswordResetCode(Long userId, String codeHash, LocalDateTime expiresAt) {
        this.userId = userId;
        this.codeHash = codeHash;
        this.expiresAt = expiresAt;
    }

    public boolean usable(LocalDateTime now, int maxAttempts) {
        return !used && attempts < maxAttempts && now.isBefore(expiresAt);
    }

    public void failAttempt() {
        attempts++;
    }

    public void markUsed() {
        used = true;
    }
}
