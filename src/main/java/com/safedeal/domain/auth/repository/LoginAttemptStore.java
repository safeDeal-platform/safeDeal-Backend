package com.safedeal.domain.auth.repository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Repository;

import java.time.Duration;
import java.util.List;

@Slf4j
@Repository
@RequiredArgsConstructor
public class LoginAttemptStore {

    private static final String KEY_PREFIX = "auth:login-fail:v1:";
    private static final String LOCK_KEY_PREFIX = "auth:login-lock:v1:";

    private static final int LOCK_THRESHOLD = 5;

    private static final Duration BASE_LOCK = Duration.ofMinutes(1);
    private static final Duration MAX_LOCK = Duration.ofMinutes(15);

    private static final Duration FAILURE_MEMORY = MAX_LOCK.multipliedBy(2);

    private final StringRedisTemplate redisTemplate;
    private final RedisScript<Long> loginFailureScript;

    public boolean isLocked(String accountKey, String ip) {
        try {
            return Boolean.TRUE.equals(redisTemplate.hasKey(LOCK_KEY_PREFIX + suffix(accountKey, ip)));
        } catch (RuntimeException e) {
            log.warn("로그인 잠금 조회 실패 - fail-open으로 통과시킨다. reason={}", e.getClass().getSimpleName());
            return false;
        }
    }

    public long recordFailure(String accountKey, String ip) {
        try {
            String suffix = suffix(accountKey, ip);
            Long count = redisTemplate.execute(
                    loginFailureScript,
                    List.of(KEY_PREFIX + suffix, LOCK_KEY_PREFIX + suffix),
                    String.valueOf(FAILURE_MEMORY.toSeconds()),
                    String.valueOf(LOCK_THRESHOLD),
                    String.valueOf(BASE_LOCK.toSeconds()),
                    String.valueOf(MAX_LOCK.toSeconds()));
            return count == null ? 0 : count;
        } catch (RuntimeException e) {
            log.warn("로그인 실패 기록 실패 - reason={}", e.getClass().getSimpleName());
            return 0;
        }
    }

    public void clear(String accountKey, String ip) {
        try {
            String suffix = suffix(accountKey, ip);
            redisTemplate.delete(List.of(KEY_PREFIX + suffix, LOCK_KEY_PREFIX + suffix));
        } catch (RuntimeException e) {
            log.warn("로그인 실패 카운터 정리 실패 - reason={}", e.getClass().getSimpleName());
        }
    }

    private String suffix(String accountKey, String ip) {
        return accountKey + ":" + ip;
    }
}
