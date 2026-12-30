package com.safedeal.domain.auth.exception;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

class AuthErrorCodeTest {

    @Test
    @DisplayName("한 번 공개한 인증 에러 코드는 이름·번호·상태가 바뀌지 않는다")
    void publishedCodesNeverChange() {
        assertThat(AuthErrorCode.values())
                .extracting(AuthErrorCode::name, AuthErrorCode::getCode, AuthErrorCode::getStatus)
                .startsWith(
                        tuple("DUPLICATE_EMAIL", "AUTH001", HttpStatus.CONFLICT),
                        tuple("DUPLICATE_NICKNAME", "AUTH002", HttpStatus.CONFLICT),
                        tuple("INVALID_CREDENTIALS", "AUTH003", HttpStatus.UNAUTHORIZED),
                        tuple("INVALID_TOKEN", "AUTH004", HttpStatus.UNAUTHORIZED),
                        tuple("ACCOUNT_NOT_ACTIVE", "AUTH005", HttpStatus.FORBIDDEN),
                        tuple("TOO_MANY_LOGIN_ATTEMPTS", "AUTH006", HttpStatus.TOO_MANY_REQUESTS),
                        tuple("REFRESH_TOKEN_MISSING", "AUTH007", HttpStatus.UNAUTHORIZED),
                        tuple("INVALID_EMAIL_VERIFICATION_TOKEN", "AUTH008", HttpStatus.BAD_REQUEST),
                        tuple("INVALID_PASSWORD_RESET_TOKEN", "AUTH009", HttpStatus.BAD_REQUEST),
                        tuple("TOO_MANY_MAIL_REQUESTS", "AUTH010", HttpStatus.TOO_MANY_REQUESTS),
                        tuple("OAUTH_INVALID_STATE", "AUTH011", HttpStatus.BAD_REQUEST),
                        tuple("OAUTH_PROVIDER_FAILED", "AUTH012", HttpStatus.BAD_GATEWAY),
                        tuple("OAUTH_CANCELLED", "AUTH013", HttpStatus.BAD_REQUEST),
                        tuple("OAUTH_EMAIL_REQUIRED", "AUTH014", HttpStatus.BAD_REQUEST),
                        tuple("OAUTH_LINK_UNAVAILABLE", "AUTH015", HttpStatus.CONFLICT),
                        tuple("INVALID_OAUTH_SIGNUP_TICKET", "AUTH016", HttpStatus.BAD_REQUEST),
                        tuple("PASSWORD_ALREADY_SET", "AUTH017", HttpStatus.CONFLICT));
    }

    @Test
    @DisplayName("새 코드는 맨 뒤에 다음 번호로 붙인다 — 겹치거나 건너뛴 번호가 없다")
    void codesAreNumberedWithoutGaps() {
        assertThat(AuthErrorCode.values())
                .extracting(AuthErrorCode::getCode)
                .containsExactlyElementsOf(IntStream.rangeClosed(1, AuthErrorCode.values().length)
                        .mapToObj("AUTH%03d"::formatted)
                        .toList());
    }

    @Test
    @DisplayName("로그인 잠금 안내에는 횟수나 시간을 적지 않는다 — 공격자가 잠금 기준을 알 수 없다 (AUTH-8)")
    void lockMessageHidesThreshold() {
        assertThat(AuthErrorCode.TOO_MANY_LOGIN_ATTEMPTS.getMessage()).doesNotContainPattern("\\d");
    }
}
