package com.safedeal.global.security;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

@Slf4j
@Component
@RequiredArgsConstructor
public class TokenBlacklist {

    private static final String KEY_PREFIX = "auth:blacklist:v1:";
    private static final String VALUE = "1";

    private final StringRedisTemplate redisTemplate;

    public void add(String jti, Instant expiresAt) {
        Duration ttl = Duration.between(Instant.now(), expiresAt);
        if (ttl.isNegative() || ttl.isZero()) {
            return;
        }
        try {
            redisTemplate.opsForValue().set(KEY_PREFIX + jti, VALUE, ttl);
        } catch (RuntimeException e) {
            log.warn("블랙리스트 등록 실패 - 해당 access는 만료까지 유효하게 남는다. reason={}",
                    e.getClass().getSimpleName());
        }
    }

    public boolean contains(String jti) {
        try {
            return Boolean.TRUE.equals(redisTemplate.hasKey(KEY_PREFIX + jti));
        } catch (RuntimeException e) {
            log.warn("블랙리스트 조회 실패 - fail-open으로 통과시킨다. reason={}", e.getClass().getSimpleName());
            return false;
        }
    }
}
