package com.safedeal.global.security;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import com.safedeal.global.security.JwtTokenProvider.IssuedToken;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@ExtendWith(OutputCaptureExtension.class)
class JwtTokenProviderTest {

    private final JwtTokenProvider provider = new JwtTokenProvider(propertiesWithSecretOf(32));

    @Test
    @DisplayName("access와 refresh는 서로 바꿔 쓸 수 없다 (AUTH-2·AUTH-3)")
    void accessAndRefreshAreNotInterchangeable() {
        IssuedToken access = provider.issueAccess(42L, "USER");
        IssuedToken refresh = provider.issueRefresh(42L);

        assertThat(provider.resolveAccess(refresh.value())).isEmpty();
        assertThat(provider.resolveRefresh(access.value())).isEmpty();
    }

    @Test
    @DisplayName("서명 키가 32바이트보다 짧으면 설정 이름을 알려 주며 기동을 막는다 (AUTH-COM, AUTH-M43)")
    void refusesShortSecret() {
        assertThatThrownBy(() -> new JwtTokenProvider(propertiesWithSecretOf(31)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("app.jwt.secret");
        assertThatCode(() -> new JwtTokenProvider(propertiesWithSecretOf(32))).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("읽지 못한 토큰의 원문은 로그에 남기지 않는다 (AUTH-COM)")
    void neverLogsTokenText(CapturedOutput output) {
        String broken = provider.issueAccess(42L, "USER").value() + "x";
        Logger logger = (Logger) LoggerFactory.getLogger(JwtTokenProvider.class);
        Level original = logger.getLevel();
        logger.setLevel(Level.DEBUG);
        try {
            assertThat(provider.resolveAccess(broken)).isEmpty();
        } finally {
            logger.setLevel(original);
        }

        assertThat(output).contains("JWT 해석 실패", "SignatureException").doesNotContain(broken);
    }

    @Test
    @DisplayName("저장용 해시는 원문을 되돌릴 수 없는 SHA-256 16진수 64자다 (AUTH-3·AUTH-6·AUTH-7)")
    void hashIsSha256Hex() {
        assertThat(JwtTokenProvider.hash("abc"))
                .isEqualTo("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }

    private static JwtProperties propertiesWithSecretOf(int bytes) {
        JwtProperties properties = new JwtProperties();
        properties.setSecret("k".repeat(bytes));
        properties.setAccessTtl(Duration.ofMinutes(30));
        properties.setRefreshTtl(Duration.ofDays(3));
        return properties;
    }
}
