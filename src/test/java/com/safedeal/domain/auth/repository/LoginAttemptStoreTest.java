package com.safedeal.domain.auth.repository;

import com.safedeal.domain.auth.dto.LoginRequest;
import com.safedeal.domain.auth.exception.AuthErrorCode;
import com.safedeal.domain.auth.service.AuthCommandService;
import com.safedeal.global.exception.BusinessException;
import com.safedeal.global.security.JwtTokenProvider;
import com.safedeal.testsupport.IntegrationTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class LoginAttemptStoreTest extends IntegrationTestSupport {

    private static final String IP = "10.0.0.1";

    @Autowired LoginAttemptStore store;
    @Autowired AuthCommandService authCommandService;
    @Autowired StringRedisTemplate redisTemplate;

    @Test
    @DisplayName("잠금이 풀린 뒤 또 틀리면 잠금 시간이 1→2→4→8→15분으로 늘고 15분에서 멈춘다 (AUTH-8, AUTH-M34)")
    void lockEscalatesAfterEachUnlock() {
        String account = "acct-" + UUID.randomUUID();
        String lockKey = "auth:login-lock:v1:" + account + ":" + IP;
        String countKey = "auth:login-fail:v1:" + account + ":" + IP;
        for (int attempt = 1; attempt <= 4; attempt++) {
            store.recordFailure(account, IP);
        }
        assertThat(store.isLocked(account, IP)).isFalse();

        for (long minutes : new long[]{1, 2, 4, 8, 15, 15}) {
            store.recordFailure(account, IP);

            assertThat(store.isLocked(account, IP)).isTrue();
            assertThat(redisTemplate.getExpire(lockKey, TimeUnit.SECONDS))
                    .as("%d분 잠금", minutes)
                    .isBetween(minutes * 60 - 5, minutes * 60);

            assertThat(redisTemplate.getExpire(countKey, TimeUnit.SECONDS))
                    .as("실패 횟수 기억 시간")
                    .isBetween(30 * 60L - 5, 30 * 60L);

            assertThat(redisTemplate.delete(lockKey)).isTrue();
            assertThat(store.isLocked(account, IP)).isFalse();
        }
    }

    @Test
    @DisplayName("실패가 수천 번 쌓여도 잠금은 15분을 넘지 않는다 (AUTH-8, AUTH-M34)")
    void lockStaysAtMaximumForHugeFailureCount() {
        String account = "acct-" + UUID.randomUUID();
        redisTemplate.opsForValue().set("auth:login-fail:v1:" + account + ":" + IP, "5000");

        store.recordFailure(account, IP);

        assertThat(redisTemplate.getExpire("auth:login-lock:v1:" + account + ":" + IP, TimeUnit.SECONDS))
                .isBetween(15 * 60L - 5, 15 * 60L);
    }

    @Test
    @DisplayName("기억 시간은 첫 실패가 아니라 마지막 실패부터 센다 (AUTH-8, AUTH-M34)")
    void failureMemoryRestartsOnEveryFailure() {
        String account = "acct-" + UUID.randomUUID();
        String countKey = "auth:login-fail:v1:" + account + ":" + IP;
        store.recordFailure(account, IP);

        assertThat(redisTemplate.expire(countKey, Duration.ofSeconds(60))).isTrue();
        store.recordFailure(account, IP);

        assertThat(redisTemplate.getExpire(countKey, TimeUnit.SECONDS)).isBetween(30 * 60L - 5, 30 * 60L);
    }

    @Test
    @DisplayName("실패 횟수 키가 사라지면(기억 시간 만료) 다음 실패는 1회부터 다시 센다 (AUTH-8)")
    void failureCountRestartsWhenCountKeyIsGone() {
        String account = "acct-" + UUID.randomUUID();
        String lockKey = "auth:login-lock:v1:" + account + ":" + IP;
        String countKey = "auth:login-fail:v1:" + account + ":" + IP;
        for (int attempt = 1; attempt <= 5; attempt++) {
            store.recordFailure(account, IP);
        }

        assertThat(redisTemplate.delete(lockKey)).isTrue();
        assertThat(redisTemplate.delete(countKey)).isTrue();

        assertThat(store.recordFailure(account, IP)).isEqualTo(1);
        assertThat(store.isLocked(account, IP)).isFalse();
    }

    @Test
    @DisplayName("실패 기록과 로그인 성공이 동시에 일어나도 실패 횟수 없이 잠금만 남지 않는다 (AUTH-8)")
    void concurrentClearNeverLeavesOrphanLock() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 300; round++) {
                String account = "race-" + UUID.randomUUID();
                String lockKey = "auth:login-lock:v1:" + account + ":" + IP;
                String countKey = "auth:login-fail:v1:" + account + ":" + IP;
                for (int attempt = 1; attempt <= 4; attempt++) {
                    store.recordFailure(account, IP);
                }

                CyclicBarrier barrier = new CyclicBarrier(2);
                Future<?> failure = pool.submit(() -> {
                    barrier.await(5, TimeUnit.SECONDS);
                    return store.recordFailure(account, IP);
                });
                Future<?> success = pool.submit(() -> {
                    barrier.await(5, TimeUnit.SECONDS);
                    store.clear(account, IP);
                    return null;
                });
                failure.get(10, TimeUnit.SECONDS);
                success.get(10, TimeUnit.SECONDS);

                boolean orphanLock = Boolean.TRUE.equals(redisTemplate.hasKey(lockKey))
                        && !Boolean.TRUE.equals(redisTemplate.hasKey(countKey));
                assertThat(orphanLock).as("%d번째 반복에서 실패 횟수 없이 잠금만 남음", round).isFalse();
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @DisplayName("로그인 성공(clear)은 실패 횟수와 잠금을 함께 지운다 (AUTH-8)")
    void clearResetsCountAndLock() {
        String account = "acct-" + UUID.randomUUID();
        for (int attempt = 1; attempt <= 5; attempt++) {
            store.recordFailure(account, IP);
        }
        assertThat(store.isLocked(account, IP)).isTrue();

        store.clear(account, IP);

        assertThat(store.isLocked(account, IP)).isFalse();
        store.recordFailure(account, IP);
        assertThat(store.isLocked(account, IP)).isFalse();
    }

    @Test
    @DisplayName("잠금은 계정과 IP를 함께 본다 — 같은 계정의 다른 IP도, 같은 IP의 다른 계정도 잠기지 않는다 (AUTH-8, AUTH-M35)")
    void lockIsScopedToAccountAndIp() {
        String account = "acct-" + UUID.randomUUID();
        for (int attempt = 1; attempt <= 5; attempt++) {
            store.recordFailure(account, IP);
        }

        assertThat(store.isLocked(account, IP)).isTrue();
        assertThat(store.isLocked(account, "10.0.0.2")).isFalse();
        assertThat(store.recordFailure(account, "10.0.0.2")).isEqualTo(1);
        String neighbour = "acct-" + UUID.randomUUID();
        assertThat(store.isLocked(neighbour, IP)).isFalse();
        assertThat(store.recordFailure(neighbour, IP)).isEqualTo(1);
    }

    @Test
    @DisplayName("Redis가 죽어 잠금을 확인·기록하지 못해도 로그인은 막지 않는다 (AUTH-8, AUTH-M37)")
    void redisFailureLetsLoginThrough() {
        StringRedisTemplate redisDown = mock(StringRedisTemplate.class, call -> {
            throw new RedisConnectionFailureException("redis down");
        });
        LoginAttemptStore storeWithoutRedis = new LoginAttemptStore(redisDown, RedisScript.of("return 0", Long.class));

        assertThat(storeWithoutRedis.isLocked("acct", IP)).isFalse();
        assertThat(storeWithoutRedis.recordFailure("acct", IP)).isZero();
        assertThatCode(() -> storeWithoutRedis.clear("acct", IP)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("로그인 실패 기록에는 이메일 원문 대신 해시만 남긴다 (AUTH-8)")
    void failureKeysHoldHashedEmailOnly() {
        String email = "fail-key-" + UUID.randomUUID() + "@safedeal.test";

        assertLoginRejected(email, AuthErrorCode.INVALID_CREDENTIALS);

        assertThat(redisTemplate.opsForValue().get("auth:login-fail:v1:" + JwtTokenProvider.hash(email) + ":" + IP))
                .isEqualTo("1");
        assertThat(redisTemplate.keys("*" + email + "*")).isEmpty();
    }

    @Test
    @DisplayName("잠긴 동안의 로그인 시도는 실패 횟수를 올리지 않는다 (AUTH-8)")
    void attemptsWhileLockedAreNotCounted() {
        String email = "locked-" + UUID.randomUUID() + "@safedeal.test";
        for (int attempt = 1; attempt <= 5; attempt++) {
            assertLoginRejected(email, AuthErrorCode.INVALID_CREDENTIALS);
        }

        assertLoginRejected(email, AuthErrorCode.TOO_MANY_LOGIN_ATTEMPTS);
        assertLoginRejected(email, AuthErrorCode.TOO_MANY_LOGIN_ATTEMPTS);

        assertThat(redisTemplate.opsForValue().get("auth:login-fail:v1:" + JwtTokenProvider.hash(email) + ":" + IP))
                .isEqualTo("5");
    }

    private void assertLoginRejected(String email, AuthErrorCode expected) {
        assertThatThrownBy(() -> authCommandService.login(new LoginRequest(email, "wrong-pass-1!"), IP))
                .matches(t -> t instanceof BusinessException e && e.getErrorCode() == expected);
    }
}
