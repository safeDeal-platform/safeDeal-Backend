package com.safedeal.domain.auth.service;

import com.safedeal.domain.auth.dto.LoginRequest;
import com.safedeal.domain.auth.exception.AuthErrorCode;
import com.safedeal.domain.auth.repository.LoginAttemptStore;
import com.safedeal.domain.auth.repository.MailSendRateLimiter;
import com.safedeal.domain.auth.repository.RefreshTokenStore;
import com.safedeal.domain.user.entity.User;
import com.safedeal.domain.user.repository.UserRepository;
import com.safedeal.global.exception.BusinessException;
import com.safedeal.global.security.JwtProperties;
import com.safedeal.global.security.JwtTokenProvider;
import com.safedeal.global.security.JwtTokenProvider.AccessClaims;
import com.safedeal.global.security.JwtTokenProvider.RefreshClaims;
import com.safedeal.global.security.TokenBlacklist;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockingDetails;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

@ExtendWith(MockitoExtension.class)
class AuthCommandServiceTest {

    private static final String EMAIL = "minsu@test.com";
    private static final String IP = "198.51.100.3";
    private static final Instant FAR_FUTURE = Instant.parse("2100-01-01T00:00:00Z");

    @Mock
    UserRepository userRepository;

    @Mock
    PasswordEncoder passwordEncoder;

    @Mock
    JwtTokenProvider tokenProvider;

    @Mock
    RefreshTokenStore refreshTokenStore;

    @Mock
    TokenBlacklist tokenBlacklist;

    @Mock
    LoginAttemptStore loginAttemptStore;

    @Mock
    MailSendRateLimiter mailSendRateLimiter;

    @Mock
    EmailVerificationService emailVerificationService;

    AuthCommandService service;

    @BeforeEach
    void setUp() {
        given(passwordEncoder.encode(anyString())).willReturn("hash-of-nobody");
        service = new AuthCommandService(userRepository, passwordEncoder, tokenProvider, refreshTokenStore,
                tokenBlacklist, loginAttemptStore, mailSendRateLimiter, emailVerificationService);
    }

    @Test
    @DisplayName("없는 계정과 비밀번호 없는 계정도 대조를 한 번 해서 응답 속도로 가입 여부를 알 수 없다 (AUTH-2, AUTH-M08)")
    void comparesPasswordEvenWithNothingToCompare() {
        given(userRepository.findByEmailAndDeletedAtIsNull(EMAIL))
                .willReturn(Optional.empty(), Optional.of(User.createOauth(EMAIL, "민수")));

        for (int attempt = 0; attempt < 2; attempt++) {
            assertThatThrownBy(() -> service.login(new LoginRequest(EMAIL, "guess"), IP))
                    .isInstanceOfSatisfying(BusinessException.class,
                            e -> assertThat(e.getErrorCode()).isEqualTo(AuthErrorCode.INVALID_CREDENTIALS));
        }

        verify(passwordEncoder, times(2)).matches("guess", "hash-of-nobody");
    }

    @Test
    @DisplayName("재사용된 refresh를 보고 전 기기를 끊다가 실패하면 401로 감추지 않고 그대로 실패한다 (AUTH-3, AUTH-M16)")
    void failedRevokeAllIsNotHidden() {
        given(tokenProvider.resolveRefresh("reused"))
                .willReturn(Optional.of(new RefreshClaims(42L, "jti-1", FAR_FUTURE)));
        given(refreshTokenStore.find(42L, "jti-1")).willReturn(Optional.empty());
        willThrow(new RedisConnectionFailureException("redis down")).given(refreshTokenStore).revokeAll(42L);

        assertThatThrownBy(() -> service.reissue("reused")).isInstanceOf(RedisConnectionFailureException.class);
    }

    @Test
    @DisplayName("Redis가 죽어 있어도 로그아웃은 오류 없이 끝난다 (AUTH-4, AUTH-M17)")
    void logoutFinishesWithoutRedis() {
        StringRedisTemplate deadRedis = mock(StringRedisTemplate.class, call -> {
            throw new RedisConnectionFailureException("redis down");
        });
        AuthCommandService offline = new AuthCommandService(userRepository, passwordEncoder, tokenProvider,
                new RefreshTokenStore(deadRedis, new JwtProperties()), new TokenBlacklist(deadRedis),
                loginAttemptStore, mailSendRateLimiter, emailVerificationService);
        given(tokenProvider.resolveAccess("access"))
                .willReturn(Optional.of(new AccessClaims(42L, "USER", "jti-access", FAR_FUTURE)));
        given(tokenProvider.resolveRefresh("refresh"))
                .willReturn(Optional.of(new RefreshClaims(42L, "jti-refresh", FAR_FUTURE)));

        assertThatCode(() -> offline.logout("access", "refresh")).doesNotThrowAnyException();

        assertThat(mockingDetails(deadRedis).getInvocations())
                .extracting(call -> call.getMethod().getName()).containsExactly("opsForValue", "opsForHash");
    }
}
