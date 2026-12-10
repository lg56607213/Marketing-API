-- 아이디·비밀번호 찾기: 계정마다 복구용 이메일을 두고, 비밀번호 재설정 인증번호를 저장한다.
ALTER TABLE users ADD COLUMN recovery_email VARCHAR(255) NULL;
CREATE INDEX idx_users_recovery_email ON users (recovery_email);

CREATE TABLE password_reset_codes (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    user_id     BIGINT       NOT NULL,
    code_hash   VARCHAR(64)  NOT NULL,
    expires_at  DATETIME(6)  NOT NULL,
    used        BIT          NOT NULL DEFAULT 0,
    attempts    INT          NOT NULL DEFAULT 0,
    created_at  DATETIME(6)  NOT NULL,
    updated_at  DATETIME(6)  NOT NULL,
    INDEX idx_prc_user (user_id, created_at)
);
