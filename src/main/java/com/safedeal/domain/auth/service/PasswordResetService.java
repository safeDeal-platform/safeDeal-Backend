package com.safedeal.domain.auth.service;

import com.safedeal.domain.auth.entity.PasswordResetToken;
import com.safedeal.domain.auth.exception.AuthErrorCode;
import com.safedeal.domain.auth.repository.MailSendRateLimiter;
import com.safedeal.domain.auth.repository.PasswordResetTokenRepository;
import com.safedeal.domain.auth.repository.RefreshTokenStore;
import com.safedeal.domain.user.entity.User;
import com.safedeal.domain.user.repository.UserRepository;
import com.safedeal.global.exception.BusinessException;
import com.safedeal.global.mail.MailDispatch;
import com.safedeal.global.mail.MailProperties;
import com.safedeal.global.mail.MailSender;
import com.safedeal.global.security.JwtTokenProvider;
import com.safedeal.global.util.EmailNormalizer;
import com.safedeal.global.util.SecureToken;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class PasswordResetService {

    private static final Duration TTL = Duration.ofMinutes(30);
    private static final String SUBJECT = "[SafeDeal] 비밀번호 재설정 안내";
    private static final String SETUP_SUBJECT = "[SafeDeal] 비밀번호 설정 안내";

    private final PasswordResetTokenRepository tokenRepository;
    private final MailSendRateLimiter mailSendRateLimiter;
    private final UserRepository userRepository;
    private final RefreshTokenStore refreshTokenStore;
    private final PasswordEncoder passwordEncoder;
    private final MailSender mailSender;
    private final MailProperties mailProperties;

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void requestReset(String email, String clientIp) {
        String normalizedEmail = EmailNormalizer.normalize(email);
        if (!mailSendRateLimiter.allowPasswordResetRequest(JwtTokenProvider.hash(normalizedEmail), clientIp)) {
            throw new BusinessException(AuthErrorCode.TOO_MANY_MAIL_REQUESTS);
        }
        Optional<User> found = userRepository.findByEmailAndDeletedAtIsNull(normalizedEmail);
        if (found.isEmpty()) {
            return;
        }
        User user = userRepository.findForPasswordResetUpdate(found.get().getId()).orElse(null);
        if (user == null) {
            return;
        }

        if (!user.hasPassword()) {
            MailDispatch.afterCommit(mailSender, user.getEmail(), SUBJECT,
                    "이 계정은 소셜 로그인(구글/카카오)으로 만들어져 재설정할 비밀번호가 없습니다.\n"
                            + "가입에 사용한 소셜 계정으로 로그인해 주세요.\n"
                            + mailProperties.getBaseUrl() + "/login");
            return;
        }

        String link = issueLink(user);
        MailDispatch.afterCommit(mailSender, user.getEmail(), SUBJECT,
                "아래 링크에서 새 비밀번호를 설정해 주세요. 링크는 30분 동안 유효합니다.\n"
                        + "새 링크를 요청하면 이전 링크는 사용할 수 없습니다.\n" + link);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void requestSetup(Long userId) {
        if (!mailSendRateLimiter.allowPasswordSetupRequest(userId)) {
            throw new BusinessException(AuthErrorCode.TOO_MANY_MAIL_REQUESTS);
        }
        User user = userRepository.findForPasswordResetUpdate(userId)
                .orElseThrow(() -> new BusinessException(AuthErrorCode.INVALID_TOKEN));
        if (user.hasPassword()) {
            throw new BusinessException(AuthErrorCode.PASSWORD_ALREADY_SET);
        }

        String link = issueLink(user);
        MailDispatch.afterCommit(mailSender, user.getEmail(), SETUP_SUBJECT,
                "아래 링크에서 비밀번호를 설정해 주세요. 링크는 30분 동안 유효합니다.\n"
                        + "설정하면 카카오 로그인과 함께 이메일·비밀번호로도 로그인할 수 있습니다.\n"
                        + "본인이 요청하지 않았다면 이 메일을 무시해 주세요.\n" + link);
    }

    private String issueLink(User user) {
        Instant now = Instant.now();
        tokenRepository.markAllUsedByUserId(user.getId(), now);

        String rawToken = SecureToken.generate();
        tokenRepository.save(PasswordResetToken.issue(
                user.getId(), JwtTokenProvider.hash(rawToken), now.plus(TTL)));
        return mailProperties.getBaseUrl() + "/auth/password/reset?token=" + rawToken;
    }

    @Transactional
    public void resetPassword(String rawToken, String newPassword) {
        Instant now = Instant.now();
        PasswordResetToken token = tokenRepository.findByTokenHash(JwtTokenProvider.hash(rawToken))
                .filter(candidate -> candidate.isUsable(now))
                .orElseThrow(() -> new BusinessException(AuthErrorCode.INVALID_PASSWORD_RESET_TOKEN));

        String encoded = passwordEncoder.encode(newPassword);

        User user = userRepository.findForPasswordResetUpdate(token.getUserId())
                .orElseThrow(() -> new BusinessException(AuthErrorCode.INVALID_PASSWORD_RESET_TOKEN));

        if (tokenRepository.markUsed(token.getId(), Instant.now()) != 1) {
            throw new BusinessException(AuthErrorCode.INVALID_PASSWORD_RESET_TOKEN);
        }
        user.changePassword(encoded);
        refreshTokenStore.revokeAll(user.getId());
    }
}
