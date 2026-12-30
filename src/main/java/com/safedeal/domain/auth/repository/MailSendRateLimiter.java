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
public class MailSendRateLimiter {

    private static final String KEY_PREFIX = "auth:mail-rate:v1:";

    private static final Duration WINDOW = Duration.ofHours(1);

    private static final int PER_ADDRESS_LIMIT = 3;

    private static final int PER_IP_LIMIT = 20;

    private final StringRedisTemplate redisTemplate;
    private final RedisScript<Long> rateLimitScript;

    public boolean allowSignup(String ip) {
        return allow("signup:ip:" + ip, PER_IP_LIMIT);
    }

    public boolean allowPasswordResetRequest(String emailHash, String ip) {
        return allow("reset:addr:" + emailHash, PER_ADDRESS_LIMIT)
                && allow("reset:ip:" + ip, PER_IP_LIMIT);
    }

    public boolean allowVerificationResend(Long userId) {
        return allow("verify:user:" + userId, PER_ADDRESS_LIMIT);
    }

    public boolean allowPasswordSetupRequest(Long userId) {
        return allow("setup:user:" + userId, PER_ADDRESS_LIMIT);
    }

    private boolean allow(String suffix, int limit) {
        try {
            Long count = redisTemplate.execute(
                    rateLimitScript,
                    List.of(KEY_PREFIX + suffix),
                    String.valueOf(WINDOW.toSeconds()));
            return count == null || count <= limit;
        } catch (RuntimeException e) {
            log.warn("메일 발송 제한 조회 실패 - fail-open으로 통과시킨다. reason={}", e.getClass().getSimpleName());
            return true;
        }
    }
}
