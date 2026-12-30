package com.safedeal.global.mail;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@Getter
@Setter
@ConfigurationProperties(prefix = "app.mail")
public class MailProperties {

    private String provider = "log";

    private String from = "onboarding@resend.dev";

    private String apiKey;

    private String baseUrl = "http://localhost:3000";
}
