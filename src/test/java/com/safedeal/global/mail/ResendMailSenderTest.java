package com.safedeal.global.mail;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@ExtendWith(OutputCaptureExtension.class)
class ResendMailSenderTest {

    private static final String ENDPOINT = "https://api.resend.com/emails";
    private static final String TO = "minsu@test.com";
    private static final String SUBJECT = "[SafeDeal] 비밀번호 재설정";
    private static final String BODY = "https://safedeal.example.com/auth/password/reset?token=secret-link";

    private MailProperties properties;

    @BeforeEach
    void setUp() {
        properties = new MailProperties();
        properties.setFrom("no-reply@safedeal.example.com");
        properties.setApiKey("test-api-key");
    }

    @Test
    @DisplayName("받는 사람·제목·본문을 담아 Resend에 보내고, 주소와 본문은 로그에 남기지 않는다 (AUTH-6·AUTH-7)")
    void postsMailToResend(CapturedOutput output) {
        ResendMailSender sender = new ResendMailSender(properties);
        MockRestServiceServer resend = connectFakeServer(sender);
        resend.expect(requestTo(ENDPOINT))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer test-api-key"))
                .andExpect(content().json("""
                        {"from":"no-reply@safedeal.example.com","to":["%s"],"subject":"%s","text":"%s"}
                        """.formatted(TO, SUBJECT, BODY)))
                .andRespond(withSuccess("{\"id\":\"1\"}", MediaType.APPLICATION_JSON));

        sender.send(TO, SUBJECT, BODY);

        resend.verify();
        assertThat(output).doesNotContain(TO, "secret-link");
    }

    @Test
    @DisplayName("발송이 실패해도 가입은 계속되도록 예외를 올리지 않고, 주소와 본문은 로그에 남기지 않는다 (AUTH-6, AUTH-M46)")
    void swallowsFailureWithoutLoggingPersonalData(CapturedOutput output) {
        ResendMailSender sender = new ResendMailSender(properties);
        connectFakeServer(sender).expect(requestTo(ENDPOINT))
                .andRespond(withStatus(HttpStatus.INTERNAL_SERVER_ERROR).body("rejected " + TO));

        sender.send(TO, SUBJECT, BODY);

        assertThat(output).contains("메일 발송 실패", SUBJECT, "InternalServerError")
                .doesNotContain(TO, "secret-link");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", " "})
    @DisplayName("Resend를 쓰는데 API 키가 비면 기동을 막는다 (AUTH-COM, AUTH-M46)")
    void refusesToStartWithoutApiKey(String apiKey) {
        properties.setApiKey(apiKey);

        assertThatThrownBy(() -> new ResendMailSender(properties))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("app.mail.api-key");
    }

    private static MockRestServiceServer connectFakeServer(ResendMailSender sender) {
        RestClient.Builder builder = ((RestClient) ReflectionTestUtils.getField(sender, "restClient")).mutate();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        ReflectionTestUtils.setField(sender, "restClient", builder.build());
        return server;
    }
}
