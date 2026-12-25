package com.safedeal.global.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;

class JwtPropertiesTest {

    private final ApplicationContextRunner app = new ApplicationContextRunner()
            .withUserConfiguration(Jwt.class)
            .withPropertyValues("app.jwt.access-ttl=30m", "app.jwt.refresh-ttl=3d");

    @Test
    @DisplayName("서명 키가 없거나 비면 개발용 키로 조용히 뜨지 않고 기동을 멈춘다 (AUTH-COM)")
    void refusesToStartWithoutSecret() {
        app.run(context -> assertThat(context).getFailure().rootCause().hasMessageContaining("secret"));
        app.withPropertyValues("app.jwt.secret= ")
                .run(context -> assertThat(context).getFailure().rootCause().hasMessageContaining("secret"));
        app.withPropertyValues("app.jwt.secret=" + "k".repeat(32))
                .run(context -> assertThat(context).hasNotFailed());
    }

    @EnableConfigurationProperties
    @Import(JwtProperties.class)
    static class Jwt {
    }
}
