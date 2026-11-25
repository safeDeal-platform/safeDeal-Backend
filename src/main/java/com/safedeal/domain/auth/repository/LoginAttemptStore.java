package com.safedeal.domain.auth.repository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Repository;

import java.time.Duration;
import java.util.List;

/**
 * 로그인 실패 횟수 카운터 (정책 AUTH-8 브루트포스 방어). 계정과 IP를 함께 본다 — 계정만 보면
 * 공격자가 남의 계정을 일부러 틀려 잠글 수 있고, IP만 보면 같은 공유망 사용자들이 서로를 잠근다.
 *
 * 실패가 쌓일수록 잠금 시간을 늘린다(지수 백오프). 실패 횟수와 잠금을 다른 키에 둔다 — 한 키에 두면
 * 잠금이 풀릴 때 횟수도 함께 사라져, 다음 실패가 다시 1회부터 세어져 잠금이 1분을 넘지 못한다.
 * 잠긴 동안의 요청은 비밀번호 대조 전에 막혀 횟수를 올리지 않으므로, 횟수는 잠금보다 오래 살아야 한다.
 *
 * Redis가 죽으면 통과시킨다(fail-open) —
 * 막으면 정상 사용자도 못 들어오는데, 통과시켜도 공격자는 여전히 비밀번호를 맞혀야 한다.
 *
 * 계정 식별자는 원문이 아니라 해시로 키를 만든다 — Redis 키 목록만 봐도 가입 이메일이 드러나면 안 된다.
 */
@Slf4j
@Repository
@RequiredArgsConstructor
public class LoginAttemptStore {

    private static final String KEY_PREFIX = "auth:login-fail:v1:";
    private static final String LOCK_KEY_PREFIX = "auth:login-lock:v1:";

    /** 이 횟수부터 잠근다. */
    private static final int LOCK_THRESHOLD = 5;

    private static final Duration BASE_LOCK = Duration.ofMinutes(1);
    private static final Duration MAX_LOCK = Duration.ofMinutes(15);

    /** 마지막 실패로부터 횟수를 기억하는 시간. 가장 긴 잠금(15분)이 풀린 뒤에도 15분은 남도록 2배로 둔다. */
    private static final Duration FAILURE_MEMORY = MAX_LOCK.multipliedBy(2);

    private final StringRedisTemplate redisTemplate;

    public boolean isLocked(String accountKey, String ip) {
        try {
            return Boolean.TRUE.equals(redisTemplate.hasKey(LOCK_KEY_PREFIX + suffix(accountKey, ip)));
        } catch (RuntimeException e) {
            log.warn("로그인 잠금 조회 실패 - fail-open으로 통과시킨다. reason={}", e.getClass().getSimpleName());
            return false;
        }
    }

    /** 실패를 1 올리고, 5회 이상이면 횟수에 맞는 길이로 잠근다. 반환값은 누적 실패 횟수. */
    public long recordFailure(String accountKey, String ip) {
        try {
            String suffix = suffix(accountKey, ip);
            Long count = redisTemplate.opsForValue().increment(KEY_PREFIX + suffix);
            if (count == null) {
                return 0;
            }
            // INCR과 EXPIRE 사이에 다른 요청이 끼어들면 TTL이 한 번 덜 걸릴 수 있지만 다음 실패에서 곧 복구된다.
            // rate_limit.lua를 안 쓰는 이유: 그 스크립트는 "최초 1회만 EXPIRE"라 매번 늘려야 하는 지수 백오프와 안 맞는다.
            redisTemplate.expire(KEY_PREFIX + suffix, FAILURE_MEMORY);
            if (count >= LOCK_THRESHOLD) {
                redisTemplate.opsForValue().set(LOCK_KEY_PREFIX + suffix, "1", lockDuration(count));
            }
            return count;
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

    private Duration lockDuration(long failureCount) {
        long steps = failureCount - LOCK_THRESHOLD;
        // 지수가 커지면 오버플로우가 나므로 상한 안에서만 배수를 계산한다.
        long minutes = steps >= 4 ? MAX_LOCK.toMinutes() : BASE_LOCK.toMinutes() << steps;
        return Duration.ofMinutes(Math.min(minutes, MAX_LOCK.toMinutes()));
    }

    private String suffix(String accountKey, String ip) {
        return accountKey + ":" + ip;
    }
}
