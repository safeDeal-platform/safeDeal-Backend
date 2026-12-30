package com.safedeal.domain.auth.repository;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class MailSendRateLimiterTest {

    @Test
    @DisplayName("Redis가 죽어 횟수를 못 세도 가입·재설정·재발송·비밀번호 설정 요청은 막지 않는다 (AUTH-6·AUTH-7, AUTH-M42)")
    void redisFailureLetsRequestsThrough() {
        StringRedisTemplate redisDown = mock(StringRedisTemplate.class, call -> {
            throw new RedisConnectionFailureException("redis down");
        });
        MailSendRateLimiter limiter = new MailSendRateLimiter(redisDown, RedisScript.of("return 0", Long.class));

        assertThat(limiter.allowSignup("203.0.113.1")).isTrue();
        assertThat(limiter.allowPasswordResetRequest("email-hash", "203.0.113.1")).isTrue();
        assertThat(limiter.allowVerificationResend(1L)).isTrue();
        assertThat(limiter.allowPasswordSetupRequest(1L)).isTrue();
    }
}
