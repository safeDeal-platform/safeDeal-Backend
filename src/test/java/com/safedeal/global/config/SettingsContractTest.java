package com.safedeal.global.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;

import static org.assertj.core.api.Assertions.assertThat;

class SettingsContractTest {

    private static final String SHARED = "application.yml";
    private static final String LOCAL = "application-local.yml";

    @ParameterizedTest
    @CsvSource({
            "app.jwt.secret, ${JWT_SECRET}",
            "app.mail.provider, ${MAIL_PROVIDER}",
            "app.oauth.kakao.client-id, ${KAKAO_CLIENT_ID}",
            "app.oauth.kakao.client-secret, ${KAKAO_CLIENT_SECRET}",
            "app.oauth.kakao.redirect-uri, ${KAKAO_REDIRECT_URI}",
            "app.oauth.kakao.frontend-callback-url, ${KAKAO_FRONTEND_CALLBACK_URL}"})
    @DisplayName("운영 필수 설정은 공통 파일에 기본값을 두지 않아, 빠뜨리면 조용히 뜨지 않고 기동에서 드러난다 (AUTH-COM)")
    void requiredSettingsHaveNoSharedDefault(String key, String environmentVariableOnly) throws IOException {
        assertThat(setting(SHARED, key)).isEqualTo(environmentVariableOnly);
    }

    @ParameterizedTest
    @CsvSource({
            "app.jwt.secret, ${JWT_SECRET:local-only-",
            "app.oauth.kakao.client-id, ${KAKAO_CLIENT_ID:local-dummy-",
            "app.oauth.kakao.client-secret, ${KAKAO_CLIENT_SECRET:local-dummy-"})
    @DisplayName("저장소에 올라가는 로컬 설정에는 로컬 전용 표시가 붙은 가짜 키만 둔다 (AUTH-COM)")
    void localFileHoldsOnlyMarkedFakeKeys(String key, String markedFakeDefault) throws IOException {
        assertThat(setting(LOCAL, key)).asString().startsWith(markedFakeDefault);
    }

    @Test
    @DisplayName("메일 발송 키는 저장소에 적지 않고 환경변수로만 받는다 (AUTH-COM)")
    void mailApiKeyComesOnlyFromEnvironment() throws IOException {
        assertThat(setting(SHARED, "app.mail.api-key")).isEqualTo("${RESEND_API_KEY:}");
        assertThat(setting(LOCAL, "app.mail.api-key")).isNull();
    }

    @Test
    @DisplayName("로컬은 메일 계정 없이도 흐름을 끝까지 볼 수 있게 메일을 로그로 보낸다 (AUTH-COM)")
    void localMailGoesToLogByDefault() throws IOException {
        assertThat(setting(LOCAL, "app.mail.provider")).isEqualTo("${MAIL_PROVIDER:log}");
    }

    @Test
    @DisplayName("다른 주소의 화면이 쿠키를 보내는 요청은 로컬에서만 기본으로 허용한다 (2026-11-19 결정)")
    void credentialsAreAllowedByDefaultOnlyOnLocal() throws IOException {
        assertThat(setting(SHARED, "app.cors.allow-credentials")).isEqualTo("${CORS_ALLOW_CREDENTIALS:false}");
        assertThat(setting(LOCAL, "app.cors.allow-credentials")).isEqualTo("${CORS_ALLOW_CREDENTIALS:true}");
    }

    private static Object setting(String file, String key) throws IOException {
        PropertySource<?> raw = new YamlPropertySourceLoader().load(file, new ClassPathResource(file)).getFirst();
        return raw.getProperty(key);
    }
}
