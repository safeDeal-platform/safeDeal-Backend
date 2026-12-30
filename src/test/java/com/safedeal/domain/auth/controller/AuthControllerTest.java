package com.safedeal.domain.auth.controller;

import com.safedeal.domain.auth.client.KakaoOauthProperties;
import com.safedeal.domain.auth.service.OauthCommandService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AuthControllerTest {

    @Test
    @DisplayName("카카오 로그인을 시작하지 못해도 JSON 원문 대신 프런트로 보낸다(C007) (AUTH-5)")
    void failedKakaoStartRedirectsToFrontend() {
        OauthCommandService redisDown = mock(OauthCommandService.class);
        when(redisDown.start()).thenThrow(new IllegalStateException("redis down"));
        KakaoOauthProperties properties = new KakaoOauthProperties();
        properties.setFrontendCallbackUrl("https://front.example.com/oauth/kakao");
        AuthController controller = new AuthController(null, null, null, redisDown, properties);

        ResponseEntity<Void> response = controller.startKakaoLogin();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        assertThat(response.getHeaders().getLocation()).hasToString("https://front.example.com/oauth/kakao?error=C007");
    }
}
