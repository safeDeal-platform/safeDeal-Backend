package com.safedeal.domain.auth.entity;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class OneTimeTokenTest {

    private static final Instant EXPIRES_AT = Instant.parse("2026-12-01T00:00:00Z");

    @Test
    @DisplayName("이메일 인증 링크는 만료 시각이 되는 순간부터 못 쓴다 (AUTH-6)")
    void emailVerificationTokenEndsExactlyAtExpiry() {
        EmailVerificationToken token = EmailVerificationToken.issue(42L, "hash", EXPIRES_AT);

        assertThat(token.isUsable(EXPIRES_AT.minusNanos(1))).isTrue();
        assertThat(token.isUsable(EXPIRES_AT)).isFalse();
    }

    @Test
    @DisplayName("비밀번호 재설정 링크는 만료 시각이 되는 순간부터 못 쓴다 (AUTH-7)")
    void passwordResetTokenEndsExactlyAtExpiry() {
        PasswordResetToken token = PasswordResetToken.issue(42L, "hash", EXPIRES_AT);

        assertThat(token.isUsable(EXPIRES_AT.minusNanos(1))).isTrue();
        assertThat(token.isUsable(EXPIRES_AT)).isFalse();
    }
}
