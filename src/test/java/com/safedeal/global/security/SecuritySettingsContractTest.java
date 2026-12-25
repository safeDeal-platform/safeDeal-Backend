package com.safedeal.global.security;

import com.safedeal.testsupport.IntegrationTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class SecuritySettingsContractTest extends IntegrationTestSupport {

    @Autowired
    JwtProperties jwtProperties;

    @Autowired
    PasswordEncoder passwordEncoder;

    @Test
    @DisplayName("access는 30분, refresh는 3일 동안만 쓸 수 있다 (AUTH-2·AUTH-3, AUTH-M06·M07)")
    void tokenLifetimesFollowPolicy() {
        assertThat(jwtProperties.getAccessTtl()).isEqualTo(Duration.ofMinutes(30));
        assertThat(jwtProperties.getRefreshTtl()).isEqualTo(Duration.ofDays(3));
    }

    @Test
    @DisplayName("비밀번호는 BCrypt 강도 10으로 바꿔 저장한다 (AUTH-1, NFR-4)")
    void passwordsAreStoredWithBcryptStrengthTen() {
        String stored = passwordEncoder.encode("minsu-pass-1!");

        assertThat(stored).startsWith("$2a$10$").hasSize(60);
        assertThat(passwordEncoder.matches("minsu-pass-1!", stored)).isTrue();
        assertThat(passwordEncoder.matches("minsu-pass-2!", stored)).isFalse();
    }
}
