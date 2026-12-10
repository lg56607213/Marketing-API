package com.marketingagent.domain.user;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PasswordResetCodeRepository extends JpaRepository<PasswordResetCode, Long> {
    Optional<PasswordResetCode> findFirstByUserIdOrderByIdDesc(Long userId);
    List<PasswordResetCode> findByUserIdAndUsedFalse(Long userId);
}
