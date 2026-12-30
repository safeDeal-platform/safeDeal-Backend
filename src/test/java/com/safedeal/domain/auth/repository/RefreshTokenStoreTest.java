package com.safedeal.domain.auth.repository;

import com.safedeal.domain.auth.repository.RefreshTokenStore.Entry;
import com.safedeal.global.security.JwtProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.HashOperations;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RefreshTokenStoreTest {

    private static final Instant EXPIRES_AT = Instant.parse("2026-12-01T00:00:00Z");

    @Mock
    StringRedisTemplate redisTemplate;

    @Mock
    JwtProperties jwtProperties;

    @Mock
    HashOperations<String, Object, Object> hashOperations;

    private RefreshTokenStore store() {
        return new RefreshTokenStore(redisTemplate, jwtProperties);
    }

    @Test
    @DisplayName("전체 무효화(재사용 감지·비밀번호 재설정)는 Redis 장애를 삼키지 않는다 (AUTH-3-TC004)")
    void revokeAllFailsClosed() {
        when(redisTemplate.delete(anyString()))
                .thenThrow(new RedisConnectionFailureException("redis down"));

        assertThatThrownBy(() -> store().revokeAll(1L))
                .isInstanceOf(RedisConnectionFailureException.class);
    }

    @Test
    @DisplayName("단건 폐기(로그아웃·만료된 기기 정리)는 Redis 장애를 삼키고 진행한다 (AUTH-4-TC002)")
    void revokeIsBestEffort() {
        when(redisTemplate.<Object, Object>opsForHash()).thenReturn(hashOperations);
        when(hashOperations.delete(anyString(), any()))
                .thenThrow(new RedisConnectionFailureException("redis down"));

        assertThatCode(() -> store().revoke(1L, "jti")).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("refresh 저장·조회·소진은 Redis가 죽으면 통과시키지 않고 실패시킨다 (AUTH-2·AUTH-3, AUTH-M14)")
    void saveFindAndConsumeFailClosed() {
        when(redisTemplate.<Object, Object>opsForHash())
                .thenThrow(new RedisConnectionFailureException("redis down"));

        assertThatThrownBy(() -> store().save(1L, "jti", "hash", EXPIRES_AT))
                .isInstanceOf(RedisConnectionFailureException.class);
        assertThatThrownBy(() -> store().find(1L, "jti")).isInstanceOf(RedisConnectionFailureException.class);
        assertThatThrownBy(() -> store().consume(1L, "jti")).isInstanceOf(RedisConnectionFailureException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"구분자없음", "hash|숫자아님"})
    @DisplayName("저장된 값이 깨져 있으면 없는 것으로 본다 (AUTH-3, AUTH-M15)")
    void corruptedEntryCountsAsMissing(String raw) {
        when(redisTemplate.<Object, Object>opsForHash()).thenReturn(hashOperations);
        when(hashOperations.get("auth:refresh:v1:1", "jti")).thenReturn(raw);

        assertThat(store().find(1L, "jti")).isEmpty();
    }

    @Test
    @DisplayName("저장된 만료 시각이 되는 순간부터 만료다 (AUTH-3, AUTH-M11)")
    void expiresExactlyAtStoredTime() {
        Entry entry = new Entry("hash", EXPIRES_AT);

        assertThat(entry.isExpired(EXPIRES_AT.minusNanos(1))).isFalse();
        assertThat(entry.isExpired(EXPIRES_AT)).isTrue();
    }
}
