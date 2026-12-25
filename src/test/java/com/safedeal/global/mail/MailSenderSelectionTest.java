package com.safedeal.global.mail;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Import;

import static org.assertj.core.api.Assertions.assertThat;

class MailSenderSelectionTest {

    private final ApplicationContextRunner app = new ApplicationContextRunner()
            .withUserConfiguration(Mail.class)
            .withPropertyValues("app.mail.api-key=test-api-key");

    @Test
    @DisplayName("메일 제공자가 log면 콘솔에만 찍는 구현 하나만 뜬다 (AUTH-COM)")
    void logProviderPrintsToConsole() {
        app.withPropertyValues("app.mail.provider=log").run(context ->
                assertThat(context.getBeansOfType(MailSender.class).values())
                        .singleElement().isInstanceOf(LoggingMailSender.class));
    }

    @Test
    @DisplayName("메일 제공자가 resend면 실제로 보내는 구현 하나만 뜬다 (AUTH-COM)")
    void resendProviderSendsForReal() {
        app.withPropertyValues("app.mail.provider=resend").run(context ->
                assertThat(context.getBeansOfType(MailSender.class).values())
                        .singleElement().isInstanceOf(ResendMailSender.class));
    }

    @EnableConfigurationProperties
    @Import({MailProperties.class, LoggingMailSender.class, ResendMailSender.class})
    static class Mail {
    }
}
