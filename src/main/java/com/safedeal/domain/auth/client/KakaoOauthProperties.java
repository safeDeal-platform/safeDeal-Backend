package com.safedeal.domain.auth.client;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@Getter
@Setter
@ConfigurationProperties(prefix = "app.oauth.kakao")
public class KakaoOauthProperties {

    private String clientId;

    private String clientSecret;

    private String redirectUri;

    private String frontendCallbackUrl;
}
