package com.marketingagent.domain.user;

import com.marketingagent.common.exception.BadRequestException;
import com.marketingagent.common.exception.UnauthorizedException;
import com.marketingagent.common.security.CurrentUser;
import com.marketingagent.domain.ads.report.ReportMailer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.HtmlUtils;

/**
 * 아이디·비밀번호 찾기.
 * 로그인 아이디는 이메일이 아니므로(아이디@marketing.local), 계정마다 등록한 복구 이메일로만 안내한다.
 * 가입 여부를 떠볼 수 없게 결과와 상관없이 같은 안내 문구를 돌려준다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AccountRecoveryService {

    static final String LOGIN_DOMAIN = "@marketing.local";
    static final int CODE_MINUTES = 10;
    static final int MAX_ATTEMPTS = 5;
    static final int RESEND_SECONDS = 60;
    static final String SENT = "입력하신 정보가 맞으면 복구 이메일로 안내를 보냈습니다. 메일함(스팸함 포함)을 확인해 주세요.";
    static final String BAD_CODE = "인증번호가 올바르지 않거나 만료되었습니다. 인증번호를 다시 받아 주세요.";

    private static final SecureRandom RANDOM = new SecureRandom();

    private final UserRepository userRepository;
    private final PasswordResetCodeRepository codeRepository;
    private final PasswordEncoder passwordEncoder;
    private final ReportMailer mailer;

    /** 아이디 찾기: 이 복구 이메일로 등록된 아이디를 모두 메일로 보낸다. */
    @Transactional(readOnly = true)
    public String findId(String recoveryEmail) {
        requireMailer();
        List<User> users = userRepository.findByRecoveryEmailOrderByIdAsc(normalize(recoveryEmail));
        if (!users.isEmpty()) {
            StringBuilder list = new StringBuilder();
            users.forEach(u -> list.append("<li style=\"font-size:16px;font-weight:700;margin:4px 0\">")
                    .append(HtmlUtils.htmlEscape(loginId(u.getEmail()))).append("</li>"));
            send(users.get(0).getRecoveryEmail(), "[마케팅 에이전트] 아이디 안내",
                    "<p>요청하신 아이디입니다.</p><ul>" + list + "</ul>"
                            + "<p style=\"color:#666\">본인이 요청하지 않았다면 이 메일은 무시하셔도 됩니다.</p>");
        }
        return SENT;
    }

    /** 비밀번호 찾기 1단계: 아이디와 복구 이메일이 맞으면 6자리 인증번호를 보낸다. */
    @Transactional
    public String requestReset(String email, String recoveryEmail) {
        requireMailer();
        User user = userRepository.findByEmail(email.trim()).orElse(null);
        if (user == null || user.getRecoveryEmail() == null || !user.getRecoveryEmail().equals(normalize(recoveryEmail))) {
            return SENT;
        }
        LocalDateTime now = LocalDateTime.now();
        PasswordResetCode last = codeRepository.findFirstByUserIdOrderByIdDesc(user.getId()).orElse(null);
        if (last != null && last.getCreatedAt() != null && last.getCreatedAt().isAfter(now.minusSeconds(RESEND_SECONDS))) {
            throw new BadRequestException("인증번호를 방금 보냈습니다. 1분 뒤에 다시 요청해 주세요.");
        }
        codeRepository.findByUserIdAndUsedFalse(user.getId()).forEach(PasswordResetCode::markUsed);
        String code = String.format("%06d", RANDOM.nextInt(1_000_000));
        codeRepository.save(new PasswordResetCode(user.getId(), sha256(code), now.plusMinutes(CODE_MINUTES)));
        send(user.getRecoveryEmail(), "[마케팅 에이전트] 비밀번호 재설정 인증번호",
                "<p>아이디 <b>" + HtmlUtils.htmlEscape(loginId(user.getEmail())) + "</b> 의 비밀번호 재설정 인증번호입니다.</p>"
                        + "<p style=\"font-size:28px;font-weight:800;letter-spacing:6px\">" + code + "</p>"
                        + "<p>" + CODE_MINUTES + "분 안에 입력해 주세요.</p>"
                        + "<p style=\"color:#666\">본인이 요청하지 않았다면 이 메일은 무시하셔도 됩니다. 비밀번호는 바뀌지 않습니다.</p>");
        return SENT;
    }

    /** 비밀번호 찾기 2단계: 인증번호가 맞으면 새 비밀번호로 바꾼다. 번호는 한 번만 쓸 수 있다. */
    @Transactional(noRollbackFor = BadRequestException.class)
    public String confirmReset(String email, String code, String newPassword) {
        User user = userRepository.findByEmail(email.trim()).orElseThrow(() -> new BadRequestException(BAD_CODE));
        LocalDateTime now = LocalDateTime.now();
        PasswordResetCode reset = codeRepository.findFirstByUserIdOrderByIdDesc(user.getId())
                .filter(c -> c.usable(now, MAX_ATTEMPTS))
                .orElseThrow(() -> new BadRequestException(BAD_CODE));
        if (!MessageDigest.isEqual(reset.getCodeHash().getBytes(StandardCharsets.UTF_8),
                sha256(code).getBytes(StandardCharsets.UTF_8))) {
            reset.failAttempt();
            throw new BadRequestException(BAD_CODE);
        }
        reset.markUsed();
        user.changePassword(passwordEncoder.encode(newPassword));
        log.info("비밀번호 재설정 완료: 사용자 {}", user.getId());
        return "비밀번호를 바꿨습니다. 새 비밀번호로 로그인해 주세요.";
    }

    @Transactional(readOnly = true)
    public String myRecoveryEmail() {
        return me().getRecoveryEmail();
    }

    /** 로그인한 본인의 복구 이메일을 등록·변경한다. 비우면 삭제. */
    @Transactional
    public String updateMyRecoveryEmail(String currentPassword, String recoveryEmail) {
        User user = me();
        if (!passwordEncoder.matches(currentPassword, user.getPassword())) {
            throw new BadRequestException("현재 비밀번호가 맞지 않습니다.");
        }
        user.changeRecoveryEmail(recoveryEmail);
        return user.getRecoveryEmail();
    }

    private User me() {
        Long id = CurrentUser.id();
        if (id == null) {
            throw new UnauthorizedException("로그인이 필요합니다.");
        }
        return userRepository.findById(id).orElseThrow(() -> new UnauthorizedException("로그인이 필요합니다."));
    }

    private void requireMailer() {
        if (!mailer.configured()) {
            throw new BadRequestException("메일 발송이 설정되지 않아 지금은 찾기 기능을 쓸 수 없습니다. 관리자에게 문의해 주세요.");
        }
    }

    private void send(String to, String subject, String body) {
        String html = "<div style=\"font-family:sans-serif;line-height:1.6;max-width:520px\">" + body + "</div>";
        try {
            mailer.send(List.of(to), subject, html);
        } catch (RuntimeException e) {
            log.error("계정 찾기 메일 실패: {}", e.getMessage());
            throw new BadRequestException("메일을 보내지 못했습니다. 잠시 후 다시 시도해 주세요.");
        }
    }

    static String loginId(String email) {
        return email != null && email.endsWith(LOGIN_DOMAIN) ? email.substring(0, email.length() - LOGIN_DOMAIN.length()) : email;
    }

    private static String normalize(String email) {
        return email == null ? null : email.trim().toLowerCase();
    }

    static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
