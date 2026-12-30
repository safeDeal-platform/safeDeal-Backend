package com.safedeal.domain.auth.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.Optional;

@JsonIgnoreProperties(ignoreUnknown = true)
public record KakaoProfile(Long id, @JsonProperty("kakao_account") Account account) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Account(
            @JsonProperty("email_needs_agreement") Boolean emailNeedsAgreement,
            @JsonProperty("is_email_valid") Boolean emailValid,
            @JsonProperty("is_email_verified") Boolean emailVerified,
            String email) {
    }

    public Optional<String> verifiedEmail() {
        if (account == null
                || !Boolean.FALSE.equals(account.emailNeedsAgreement())
                || !Boolean.TRUE.equals(account.emailValid())
                || !Boolean.TRUE.equals(account.emailVerified())
                || account.email() == null
                || account.email().isBlank()) {
            return Optional.empty();
        }
        return Optional.of(account.email());
    }
}
