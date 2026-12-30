package com.safedeal.domain.auth.service;

import com.safedeal.domain.user.entity.User;
import com.safedeal.global.security.JwtTokenProvider.IssuedToken;

public record AuthTokens(User user, IssuedToken access, IssuedToken refresh) {
}
