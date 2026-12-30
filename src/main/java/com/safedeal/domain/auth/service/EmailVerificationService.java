package com.safedeal.domain.auth.service;

import com.safedeal.domain.auth.entity.EmailVerificationToken;
import com.safedeal.domain.auth.exception.AuthErrorCode;
import com.safedeal.domain.auth.repository.EmailVerificationTokenRepository;
import com.safedeal.domain.auth.repository.MailSendRateLimiter;
import com.safedeal.domain.user.entity.User;
import com.safedeal.domain.user.repository.UserRepository;
import com.safedeal.global.exception.BusinessException;
import com.safedeal.global.mail.MailDispatch;
import com.safedeal.global.mail.MailProperties;
import com.safedeal.global.mail.MailSender;
import com.safedeal.global.security.JwtTokenProvider;
import com.safedeal.global.util.SecureToken;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;

@Service
@RequiredArgsConstructor
public class EmailVerificationService {

    private static final Duration TTL = Duration.ofHours(24);
    private static final String SUBJECT = "[SafeDeal] 이메일 인증을 완료해 주세요";

    private final EmailVerificationTokenRepository tokenRepository;
    private final MailSendRateLimiter mailSendRateLimiter;
    private final UserRepository userRepository;
    private final MailSender mailSender;
    private final MailProperties mailProperties;

    @Transactional
    public void sendVerificationMail(User user) {
        if (user.isEmailVerified()) {
            return;
        }
        String rawToken = SecureToken.generate();
        tokenRepository.save(EmailVerificationToken.issue(
                user.getId(), JwtTokenProvider.hash(rawToken), Instant.now().plus(TTL)));

        String link = mailProperties.getBaseUrl() + "/auth/email/verify?token=" + rawToken;
        MailDispatch.afterCommit(mailSender, user.getEmail(), SUBJECT,
                "아래 링크를 눌러 이메일 인증을 완료해 주세요. 링크는 24시간 동안 유효합니다.\n" + link);
    }

    @Transactional
    public void resendTo(Long userId) {
        if (!mailSendRateLimiter.allowVerificationResend(userId)) {
            throw new BusinessException(AuthErrorCode.TOO_MANY_MAIL_REQUESTS);
        }
        User user = userRepository.findByIdAndDeletedAtIsNull(userId)
                .orElseThrow(() -> new BusinessException(AuthErrorCode.INVALID_TOKEN));
        sendVerificationMail(user);
    }

    @Transactional
    public void verify(String rawToken) {
        Instant now = Instant.now();
        EmailVerificationToken token = tokenRepository.findByTokenHash(JwtTokenProvider.hash(rawToken))
                .filter(candidate -> candidate.isUsable(now))
                .orElseThrow(() -> new BusinessException(AuthErrorCode.INVALID_EMAIL_VERIFICATION_TOKEN));

        User user = userRepository.findByIdAndDeletedAtIsNull(token.getUserId())
                .orElseThrow(() -> new BusinessException(AuthErrorCode.INVALID_EMAIL_VERIFICATION_TOKEN));

        if (tokenRepository.markUsed(token.getId(), now) != 1) {
            throw new BusinessException(AuthErrorCode.INVALID_EMAIL_VERIFICATION_TOKEN);
        }
        user.verifyEmail();
    }
}
