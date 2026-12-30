package com.safedeal.domain.auth.service;

import com.safedeal.domain.auth.dto.LoginRequest;
import com.safedeal.domain.auth.dto.SignupRequest;
import com.safedeal.domain.auth.exception.AuthErrorCode;
import com.safedeal.domain.auth.repository.LoginAttemptStore;
import com.safedeal.domain.auth.repository.MailSendRateLimiter;
import com.safedeal.domain.auth.repository.RefreshTokenStore;
import com.safedeal.domain.user.entity.User;
import com.safedeal.domain.user.repository.UserRepository;
import com.safedeal.global.exception.BusinessException;
import com.safedeal.global.security.JwtTokenProvider;
import com.safedeal.global.security.JwtTokenProvider.IssuedToken;
import com.safedeal.global.security.TokenBlacklist;
import com.safedeal.global.util.EmailNormalizer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

@Slf4j
@Service
public class AuthCommandService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider tokenProvider;
    private final RefreshTokenStore refreshTokenStore;
    private final TokenBlacklist tokenBlacklist;
    private final LoginAttemptStore loginAttemptStore;
    private final MailSendRateLimiter mailSendRateLimiter;
    private final EmailVerificationService emailVerificationService;

    private final String dummyPasswordHash;

    public AuthCommandService(UserRepository userRepository,
                              PasswordEncoder passwordEncoder,
                              JwtTokenProvider tokenProvider,
                              RefreshTokenStore refreshTokenStore,
                              TokenBlacklist tokenBlacklist,
                              LoginAttemptStore loginAttemptStore,
                              MailSendRateLimiter mailSendRateLimiter,
                              EmailVerificationService emailVerificationService) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.tokenProvider = tokenProvider;
        this.refreshTokenStore = refreshTokenStore;
        this.tokenBlacklist = tokenBlacklist;
        this.loginAttemptStore = loginAttemptStore;
        this.mailSendRateLimiter = mailSendRateLimiter;
        this.emailVerificationService = emailVerificationService;
        this.dummyPasswordHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    @Transactional
    public AuthTokens signup(SignupRequest request, String clientIp) {
        String email = EmailNormalizer.normalize(request.email());
        if (!mailSendRateLimiter.allowSignup(clientIp)) {
            throw new BusinessException(AuthErrorCode.TOO_MANY_MAIL_REQUESTS);
        }
        if (userRepository.existsByEmail(email)) {
            throw new BusinessException(AuthErrorCode.DUPLICATE_EMAIL);
        }
        if (userRepository.existsByNickname(request.nickname())) {
            throw new BusinessException(AuthErrorCode.DUPLICATE_NICKNAME);
        }

        User user = userRepository.save(User.createLocal(
                email, passwordEncoder.encode(request.password()), request.nickname()));
        user.markLoggedIn(Instant.now());

        emailVerificationService.sendVerificationMail(user);
        return issueTokens(user);
    }

    @Transactional
    public AuthTokens login(LoginRequest request, String clientIp) {
        String email = EmailNormalizer.normalize(request.email());
        String accountKey = JwtTokenProvider.hash(email);
        if (loginAttemptStore.isLocked(accountKey, clientIp)) {
            throw new BusinessException(AuthErrorCode.TOO_MANY_LOGIN_ATTEMPTS);
        }

        User user = userRepository.findByEmailAndDeletedAtIsNull(email).orElse(null);

        boolean hasPassword = user != null && user.hasPassword();
        String hashToCompare = hasPassword ? user.getPasswordHash() : dummyPasswordHash;
        boolean passwordMatches = passwordEncoder.matches(request.password(), hashToCompare);

        if (!hasPassword || !passwordMatches) {
            loginAttemptStore.recordFailure(accountKey, clientIp);
            throw new BusinessException(AuthErrorCode.INVALID_CREDENTIALS);
        }
        if (!user.isLoginAllowed()) {
            throw new BusinessException(AuthErrorCode.ACCOUNT_NOT_ACTIVE);
        }

        loginAttemptStore.clear(accountKey, clientIp);
        user.markLoggedIn(Instant.now());
        return issueTokens(user);
    }

    @Transactional
    public AuthTokens reissue(String refreshToken) {
        var claims = tokenProvider.resolveRefresh(refreshToken)
                .orElseThrow(() -> new BusinessException(AuthErrorCode.INVALID_TOKEN));

        var entry = refreshTokenStore.find(claims.userId(), claims.jti()).orElse(null);
        if (entry == null) {
            log.warn("refresh 재사용 감지 - 해당 유저의 모든 세션을 무효화한다. userId={}", claims.userId());
            refreshTokenStore.revokeAll(claims.userId());
            throw new BusinessException(AuthErrorCode.INVALID_TOKEN);
        }

        Instant now = Instant.now();
        if (!entry.tokenHash().equals(JwtTokenProvider.hash(refreshToken)) || entry.isExpired(now)) {
            refreshTokenStore.revoke(claims.userId(), claims.jti());
            throw new BusinessException(AuthErrorCode.INVALID_TOKEN);
        }

        User user = userRepository.findById(claims.userId())
                .filter(User::isLoginAllowed)
                .orElseThrow(() -> new BusinessException(AuthErrorCode.INVALID_TOKEN));

        if (!refreshTokenStore.consume(claims.userId(), claims.jti())) {
            throw new BusinessException(AuthErrorCode.INVALID_TOKEN);
        }
        return issueTokens(user);
    }

    public void logout(String accessToken, String refreshToken) {
        if (accessToken != null) {
            tokenProvider.resolveAccess(accessToken)
                    .ifPresent(claims -> tokenBlacklist.add(claims.jti(), claims.expiresAt()));
        }
        if (refreshToken != null) {
            tokenProvider.resolveRefresh(refreshToken)
                    .ifPresent(claims -> refreshTokenStore.revoke(claims.userId(), claims.jti()));
        }
    }

    public AuthTokens issueTokens(User user) {
        IssuedToken access = tokenProvider.issueAccess(user.getId(), user.getRole().name());
        IssuedToken refresh = tokenProvider.issueRefresh(user.getId());
        refreshTokenStore.save(user.getId(), refresh.jti(),
                JwtTokenProvider.hash(refresh.value()), refresh.expiresAt());
        return new AuthTokens(user, access, refresh);
    }
}
