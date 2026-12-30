package com.safedeal.domain.auth.dto;

import com.safedeal.domain.auth.service.AuthTokens;
import com.safedeal.domain.trust.TrustScore;
import com.safedeal.domain.user.entity.User;

import java.math.BigDecimal;
import java.time.Instant;

public record AuthResponse(String publicId,
                           String nickname,
                           String role,
                           boolean emailVerified,
                           BigDecimal trustScore,
                           String accessToken,
                           long expiresIn) {

    public static AuthResponse from(AuthTokens tokens) {
        User user = tokens.user();
        return new AuthResponse(
                user.getPublicId(),
                user.getNickname(),
                user.getRole().name(),
                user.isEmailVerified(),
                TrustScore.display(user.getTrustScore()),
                tokens.access().value(),
                remainingSeconds(tokens.access().expiresAt()));
    }

    static long remainingSeconds(Instant expiresAt) {
        return Math.max(0, expiresAt.getEpochSecond() - Instant.now().getEpochSecond());
    }
}
