package com.safedeal.domain.auth.client;

import com.safedeal.global.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.anything;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;

@ExtendWith(OutputCaptureExtension.class)
class KakaoOauthClientContractTest {

    @Test
    @DisplayName("카카오가 답하지 않아도 연결은 3초, 응답은 5초까지만 기다린다 (AUTH-5, AUTH-M22)")
    void givesUpWhenKakaoDoesNotAnswer() {
        Object restClient = ReflectionTestUtils.getField(new KakaoOauthClient(new KakaoOauthProperties()), "restClient");
        Object requestFactory = ReflectionTestUtils.getField(restClient, "clientRequestFactory");
        HttpClient httpClient = (HttpClient) ReflectionTestUtils.getField(requestFactory, "httpClient");

        assertThat(httpClient.connectTimeout()).contains(Duration.ofSeconds(3));
        assertThat(ReflectionTestUtils.getField(requestFactory, "readTimeout")).isEqualTo(Duration.ofSeconds(5));
    }

    @Test
    @DisplayName("카카오 호출이 실패하면 예외 이름만 로그에 남기고 인가 코드와 응답 본문은 남기지 않는다 (AUTH-5)")
    void failureLogHidesCodeAndResponse(CapturedOutput output) {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer.bindTo(builder).build().expect(anything())
                .andRespond(withStatus(HttpStatus.BAD_REQUEST).body("denied minsu@test.com"));
        KakaoOauthProperties properties = new KakaoOauthProperties();
        properties.setClientId("rest-api-key");
        KakaoOauthClient client = new KakaoOauthClient(properties, builder.build());

        assertThatThrownBy(() -> client.fetchProfile("one-time-code"))
                .isInstanceOf(BusinessException.class)
                .hasNoCause();

        assertThat(output).contains("카카오 호출 실패", "BadRequest")
                .doesNotContain("one-time-code", "minsu@test.com");
    }

    @Test
    @DisplayName("카카오 키가 없는 팀원도 앱을 띄울 수 있도록 키가 비어도 기동을 막지 않는다 (AUTH-5)")
    void startsWithoutKakaoKeys() {
        new ApplicationContextRunner()
                .withUserConfiguration(Kakao.class)
                .withPropertyValues("app.oauth.kakao.client-id=", "app.oauth.kakao.client-secret=")
                .run(context -> assertThat(context).hasNotFailed().hasSingleBean(KakaoOauthClient.class));
    }

    @EnableConfigurationProperties
    @Import({KakaoOauthProperties.class, KakaoOauthClient.class})
    static class Kakao {
    }
}
