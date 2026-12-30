package com.safedeal.domain.auth.repository;

import com.safedeal.global.security.JwtProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Repository;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

@Slf4j
@Repository
@RequiredArgsConstructor
public class RefreshTokenStore {

    private static final String KEY_PREFIX = "auth:refresh:v1:";
    private static final String DELIMITER = "|";
    private static final Duration KEY_TTL_MARGIN = Duration.ofDays(1);

    private final StringRedisTemplate redisTemplate;
    private final JwtProperties jwtProperties;

    public record Entry(String tokenHash, Instant expiresAt) {

        public boolean isExpired(Instant now) {
            return !now.isBefore(expiresAt);
        }
    }

    public void save(Long userId, String jti, String tokenHash, Instant expiresAt) {
        String key = key(userId);
        redisTemplate.opsForHash().put(key, jti, tokenHash + DELIMITER + expiresAt.toEpochMilli());
        redisTemplate.expire(key, jwtProperties.getRefreshTtl().plus(KEY_TTL_MARGIN));
    }

    public Optional<Entry> find(Long userId, String jti) {
        Object raw = redisTemplate.opsForHash().get(key(userId), jti);
        if (raw == null) {
            return Optional.empty();
        }
        String[] parts = raw.toString().split("\\" + DELIMITER, 2);
        if (parts.length != 2) {
            log.warn("화이트리스트 값 형식이 올바르지 않아 무시한다 - userId={}", userId);
            return Optional.empty();
        }
        try {
            return Optional.of(new Entry(parts[0], Instant.ofEpochMilli(Long.parseLong(parts[1]))));
        } catch (NumberFormatException e) {
            log.warn("화이트리스트 만료 시각을 읽을 수 없어 무시한다 - userId={}", userId);
            return Optional.empty();
        }
    }

    public boolean consume(Long userId, String jti) {
        Long removed = redisTemplate.opsForHash().delete(key(userId), jti);
        return removed != null && removed == 1L;
    }

    public void revoke(Long userId, String jti) {
        try {
            redisTemplate.opsForHash().delete(key(userId), jti);
        } catch (RuntimeException e) {
            log.warn("refresh 폐기 실패 - reason={}", e.getClass().getSimpleName());
        }
    }

    public void revokeAll(Long userId) {
        redisTemplate.delete(key(userId));
    }

    private String key(Long userId) {
        return KEY_PREFIX + userId;
    }
}
