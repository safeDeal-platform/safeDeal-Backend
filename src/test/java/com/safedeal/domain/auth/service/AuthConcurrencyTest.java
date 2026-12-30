package com.safedeal.domain.auth.service;

import com.safedeal.domain.auth.dto.LoginRequest;
import com.safedeal.domain.auth.entity.EmailVerificationToken;
import com.safedeal.domain.auth.exception.AuthErrorCode;
import com.safedeal.domain.auth.repository.EmailVerificationTokenRepository;
import com.safedeal.domain.user.entity.User;
import com.safedeal.domain.user.repository.UserRepository;
import com.safedeal.global.exception.BusinessException;
import com.safedeal.global.security.JwtTokenProvider;
import com.safedeal.global.util.SecureToken;
import com.safedeal.testsupport.IntegrationTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class AuthConcurrencyTest extends IntegrationTestSupport {

    private static final int THREADS = 3;
    private static final Instant FAR_FUTURE = Instant.parse("2099-12-31T00:00:00Z");

    private static final int ROUNDS = 5;

    private static final String PASSWORD = "password123";

    @Autowired AuthCommandService authCommandService;
    @Autowired EmailVerificationService emailVerificationService;
    @Autowired EmailVerificationTokenRepository emailVerificationTokenRepository;
    @Autowired UserRepository userRepository;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired StringRedisTemplate redisTemplate;

    private final List<Long> createdUserIds = new ArrayList<>();

    private static final String REFRESH_KEY_PREFIX = "auth:refresh:v1:";

    @AfterEach
    void clear() {
        for (Long userId : createdUserIds) {
            redisTemplate.delete(REFRESH_KEY_PREFIX + userId);
        }
        emailVerificationTokenRepository.deleteAllInBatch();
        userRepository.deleteAllByIdInBatch(createdUserIds);
        createdUserIds.clear();
    }

    private User newUser() {
        long n = System.nanoTime();
        User user = userRepository.save(
                User.createLocal("auth-race-" + n + "@test.com", passwordEncoder.encode(PASSWORD), "동시인증" + n));
        createdUserIds.add(user.getId());
        redisTemplate.delete(REFRESH_KEY_PREFIX + user.getId());
        return user;
    }

    private static boolean hasCode(Throwable t, AuthErrorCode code) {
        return t instanceof BusinessException e && e.getErrorCode() == code;
    }

    private List<Throwable> runConcurrently(List<Runnable> actions) throws Exception {
        CyclicBarrier barrier = new CyclicBarrier(actions.size());
        ExecutorService pool = Executors.newFixedThreadPool(actions.size());
        try {
            List<Callable<Throwable>> tasks = new ArrayList<>();
            for (Runnable action : actions) {
                tasks.add(() -> {
                    barrier.await(5, TimeUnit.SECONDS);
                    try {
                        action.run();
                        return null;
                    } catch (Throwable t) {
                        return t;
                    }
                });
            }
            List<Throwable> failures = new ArrayList<>();
            for (Future<Throwable> future : pool.invokeAll(tasks, 30, TimeUnit.SECONDS)) {
                Throwable t = future.get();
                if (t != null) {
                    failures.add(t);
                }
            }
            return failures;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("같은 refresh로 동시에 재발급하면 한 요청만 새 토큰을 받고, 세션이 둘로 늘어나지 않는다 (AUTH-3-TC005)")
    void concurrentReissueIssuesOnce() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            User user = newUser();
            String refresh = authCommandService.login(new LoginRequest(user.getEmail(), PASSWORD), "10.0.2." + round)
                    .refresh().value();
            assertThat(redisTemplate.opsForHash().size(REFRESH_KEY_PREFIX + user.getId())).isEqualTo(1L);

            List<Throwable> failures = runConcurrently(
                    Collections.nCopies(THREADS, () -> authCommandService.reissue(refresh)));

            assertThat(failures)
                    .withFailMessage("라운드 %d: 정확히 한 요청만 성공하고 나머지는 AUTH004여야 한다: %s", round, failures)
                    .hasSize(THREADS - 1)
                    .allMatch(t -> hasCode(t, AuthErrorCode.INVALID_TOKEN));

            Long sessions = redisTemplate.opsForHash().size(REFRESH_KEY_PREFIX + user.getId());
            assertThat(sessions)
                    .withFailMessage("라운드 %d: 화이트리스트에 세션이 %d개 남았다 - 재발급이 중복됐다", round, sessions)
                    .isLessThanOrEqualTo(1L);
        }
    }

    @Test
    @DisplayName("같은 인증 링크를 동시에 여러 번 눌러도 한 번만 성공하고 계정은 인증 상태가 된다 (AUTH-6-TC007)")
    void concurrentVerifySucceedsOnce() throws Exception {
        for (int round = 0; round < ROUNDS; round++) {
            User user = newUser();
            String raw = SecureToken.generate();
            emailVerificationTokenRepository.save(EmailVerificationToken.issue(
                    user.getId(), JwtTokenProvider.hash(raw), FAR_FUTURE));

            List<Throwable> failures = runConcurrently(
                    Collections.nCopies(THREADS, () -> emailVerificationService.verify(raw)));

            assertThat(failures)
                    .withFailMessage("라운드 %d: 정확히 한 요청만 성공하고 나머지는 AUTH008이어야 한다: %s", round, failures)
                    .hasSize(THREADS - 1)
                    .allMatch(t -> hasCode(t, AuthErrorCode.INVALID_EMAIL_VERIFICATION_TOKEN));
            assertThat(userRepository.findById(user.getId()).orElseThrow().isEmailVerified())
                    .withFailMessage("라운드 %d: 한 요청이 성공했는데 계정이 인증 상태가 아니다", round)
                    .isTrue();
        }
    }
}
