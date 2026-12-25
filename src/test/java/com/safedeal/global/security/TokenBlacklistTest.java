package com.safedeal.global.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class TokenBlacklistTest {

    private static final String KEY = "auth:blacklist:v1:jti-1";
    private static final Instant FAR_FUTURE = Instant.parse("2100-01-01T00:00:00Z");
    private static final Instant LONG_AGO = Instant.parse("2026-01-01T00:00:00Z");

    @Mock
    StringRedisTemplate redisTemplate;

    @Mock
    ValueOperations<String, String> values;

    @InjectMocks
    TokenBlacklist blacklist;

    @Test
    @DisplayName("로그아웃한 access는 남은 수명만큼만 차단 목록에 둔다 (AUTH-4, AUTH-M18)")
    void blocksOnlyForRemainingLifetime() {
        given(redisTemplate.opsForValue()).willReturn(values);

        Instant before = Instant.now();
        blacklist.add("jti-1", FAR_FUTURE);
        Instant after = Instant.now();

        ArgumentCaptor<Duration> ttl = ArgumentCaptor.forClass(Duration.class);
        verify(values).set(eq(KEY), eq("1"), ttl.capture());
        assertThat(ttl.getValue())
                .isBetween(Duration.between(after, FAR_FUTURE), Duration.between(before, FAR_FUTURE));
    }

    @Test
    @DisplayName("이미 만료된 access는 차단 목록에 넣지 않는다 (AUTH-4)")
    void skipsExpiredToken() {
        blacklist.add("jti-1", LONG_AGO);

        verifyNoInteractions(redisTemplate);
    }

    @Test
    @DisplayName("Redis가 죽어 차단 목록에 못 넣어도 로그아웃은 멈추지 않는다 (AUTH-4, AUTH-M17)")
    void addSurvivesRedisFailure() {
        given(redisTemplate.opsForValue()).willThrow(new RedisConnectionFailureException("redis down"));

        assertThatCode(() -> blacklist.add("jti-1", FAR_FUTURE)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("Redis가 죽어 차단 목록을 못 읽으면 정상 사용자를 내쫓지 않고 통과시킨다 (AUTH-COM, AUTH-M40)")
    void lookupFailsOpen() {
        given(redisTemplate.hasKey(KEY)).willThrow(new RedisConnectionFailureException("redis down"));

        assertThat(blacklist.contains("jti-1")).isFalse();
    }
}
