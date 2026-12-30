package com.safedeal.domain.auth.dto;

import com.safedeal.global.security.JwtTokenProvider.IssuedToken;

public record TokenResponse(String accessToken, long expiresIn) {

    public static TokenResponse from(IssuedToken accessToken) {
        return new TokenResponse(accessToken.value(),
                AuthResponse.remainingSeconds(accessToken.expiresAt()));
    }
}
