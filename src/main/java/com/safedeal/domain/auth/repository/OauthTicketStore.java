package com.safedeal.domain.auth.repository;

import com.safedeal.global.security.JwtTokenProvider;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Repository;

import java.time.Duration;
import java.util.Optional;

@Repository
@RequiredArgsConstructor
public class OauthTicketStore {

    private static final String STATE_PREFIX = "auth:oauth-state:v1:";
    private static final String SIGNUP_PREFIX = "auth:oauth-signup:v1:";
    private static final String DELIMITER = "|";
    public static final Duration TTL = Duration.ofMinutes(10);

    private final StringRedisTemplate redisTemplate;

    public record SignupTicket(String providerUserId, String email) {
    }

    public void saveState(String state) {
        redisTemplate.opsForValue().set(STATE_PREFIX + JwtTokenProvider.hash(state), "1", TTL);
    }

    public boolean consumeState(String state) {
        return Boolean.TRUE.equals(redisTemplate.delete(STATE_PREFIX + JwtTokenProvider.hash(state)));
    }

    public void saveSignupTicket(String ticket, String providerUserId, String email) {
        redisTemplate.opsForValue().set(
                SIGNUP_PREFIX + JwtTokenProvider.hash(ticket), providerUserId + DELIMITER + email, TTL);
    }

    public Optional<SignupTicket> findSignupTicket(String ticket) {
        String raw = redisTemplate.opsForValue().get(SIGNUP_PREFIX + JwtTokenProvider.hash(ticket));
        if (raw == null) {
            return Optional.empty();
        }
        int cut = raw.indexOf(DELIMITER);
        return Optional.of(new SignupTicket(raw.substring(0, cut), raw.substring(cut + 1)));
    }

    public boolean consumeSignupTicket(String ticket) {
        return Boolean.TRUE.equals(redisTemplate.delete(SIGNUP_PREFIX + JwtTokenProvider.hash(ticket)));
    }
}
