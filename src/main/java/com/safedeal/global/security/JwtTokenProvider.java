package com.safedeal.global.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

@Slf4j
@Component
public class JwtTokenProvider {

    private static final String CLAIM_TYPE = "typ";
    private static final String CLAIM_ROLE = "role";
    private static final String TYPE_ACCESS = "access";
    private static final String TYPE_REFRESH = "refresh";

    private static final int MIN_SECRET_BYTES = 32;

    private final SecretKey key;
    private final Duration accessTtl;
    private final Duration refreshTtl;

    public JwtTokenProvider(JwtProperties properties) {
        byte[] secret = properties.getSecret().getBytes(StandardCharsets.UTF_8);
        if (secret.length < MIN_SECRET_BYTES) {
            throw new IllegalStateException(
                    "app.jwt.secret이 너무 짧습니다 - HS256은 최소 " + MIN_SECRET_BYTES + "바이트가 필요합니다.");
        }
        this.key = Keys.hmacShaKeyFor(secret);
        this.accessTtl = properties.getAccessTtl();
        this.refreshTtl = properties.getRefreshTtl();
    }

    public record IssuedToken(String value, String jti, Instant expiresAt) {
    }

    public record AccessClaims(Long userId, String role, String jti, Instant expiresAt) {
    }

    public record RefreshClaims(Long userId, String jti, Instant expiresAt) {
    }

    public IssuedToken issueAccess(Long userId, String role) {
        return issue(userId, TYPE_ACCESS, role, accessTtl);
    }

    public IssuedToken issueRefresh(Long userId) {
        return issue(userId, TYPE_REFRESH, null, refreshTtl);
    }

    private IssuedToken issue(Long userId, String type, String role, Duration ttl) {
        Instant now = Instant.now();
        Instant expiresAt = now.plus(ttl);
        String jti = UUID.randomUUID().toString();

        var builder = Jwts.builder()
                .subject(String.valueOf(userId))
                .id(jti)
                .claim(CLAIM_TYPE, type)
                .issuedAt(Date.from(now))
                .expiration(Date.from(expiresAt))
                .signWith(key);
        if (role != null) {
            builder.claim(CLAIM_ROLE, role);
        }

        return new IssuedToken(builder.compact(), jti, expiresAt);
    }

    public Optional<AccessClaims> resolveAccess(String token) {
        return parse(token, TYPE_ACCESS)
                .map(claims -> new AccessClaims(
                        Long.valueOf(claims.getSubject()),
                        claims.get(CLAIM_ROLE, String.class),
                        claims.getId(),
                        claims.getExpiration().toInstant()));
    }

    public Optional<RefreshClaims> resolveRefresh(String token) {
        return parse(token, TYPE_REFRESH)
                .map(claims -> new RefreshClaims(
                        Long.valueOf(claims.getSubject()),
                        claims.getId(),
                        claims.getExpiration().toInstant()));
    }

    private Optional<Claims> parse(String token, String expectedType) {
        try {
            Claims claims = Jwts.parser()
                    .verifyWith(key)
                    .build()
                    .parseSignedClaims(token)
                    .getPayload();
            if (!expectedType.equals(claims.get(CLAIM_TYPE, String.class))) {
                return Optional.empty();
            }
            return Optional.of(claims);
        } catch (JwtException | IllegalArgumentException e) {
            log.debug("JWT 해석 실패 - reason={}", e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    public static String hash(String token) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256을 사용할 수 없습니다.", e);
        }
    }
}
