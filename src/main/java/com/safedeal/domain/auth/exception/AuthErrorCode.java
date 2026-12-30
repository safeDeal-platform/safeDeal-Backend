package com.safedeal.domain.auth.exception;

import com.safedeal.global.exception.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

@Getter
@RequiredArgsConstructor
public enum AuthErrorCode implements ErrorCode {

    DUPLICATE_EMAIL(HttpStatus.CONFLICT, "AUTH001", "이미 사용 중인 이메일입니다."),
    DUPLICATE_NICKNAME(HttpStatus.CONFLICT, "AUTH002", "이미 사용 중인 닉네임입니다."),
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "AUTH003", "이메일 또는 비밀번호가 올바르지 않습니다."),
    INVALID_TOKEN(HttpStatus.UNAUTHORIZED, "AUTH004", "유효하지 않거나 만료된 토큰입니다."),
    ACCOUNT_NOT_ACTIVE(HttpStatus.FORBIDDEN, "AUTH005", "이용이 제한된 계정입니다."),
    TOO_MANY_LOGIN_ATTEMPTS(HttpStatus.TOO_MANY_REQUESTS, "AUTH006",
            "로그인 시도가 너무 많습니다. 잠시 후 다시 시도해 주세요."),
    REFRESH_TOKEN_MISSING(HttpStatus.UNAUTHORIZED, "AUTH007", "인증 정보가 없습니다. 다시 로그인해 주세요."),
    INVALID_EMAIL_VERIFICATION_TOKEN(HttpStatus.BAD_REQUEST, "AUTH008",
            "인증 링크가 유효하지 않거나 만료되었습니다."),
    INVALID_PASSWORD_RESET_TOKEN(HttpStatus.BAD_REQUEST, "AUTH009",
            "재설정 링크가 유효하지 않거나 만료되었습니다."),
    TOO_MANY_MAIL_REQUESTS(HttpStatus.TOO_MANY_REQUESTS, "AUTH010",
            "요청이 너무 많습니다. 잠시 후 다시 시도해 주세요."),
    OAUTH_INVALID_STATE(HttpStatus.BAD_REQUEST, "AUTH011",
            "로그인 요청이 유효하지 않거나 만료되었습니다. 다시 시도해 주세요."),
    OAUTH_PROVIDER_FAILED(HttpStatus.BAD_GATEWAY, "AUTH012",
            "카카오 로그인 처리 중 문제가 발생했습니다. 잠시 후 다시 시도해 주세요."),
    OAUTH_CANCELLED(HttpStatus.BAD_REQUEST, "AUTH013", "카카오 로그인이 취소되었습니다."),
    OAUTH_EMAIL_REQUIRED(HttpStatus.BAD_REQUEST, "AUTH014",
            "카카오 계정의 이메일 인증이 필요합니다. 카카오에서 이메일을 인증한 뒤 다시 시도해 주세요."),
    OAUTH_LINK_UNAVAILABLE(HttpStatus.CONFLICT, "AUTH015",
            "이 이메일로 가입된 계정과 카카오 계정을 연결할 수 없습니다. 기존 계정으로 로그인해 주세요."),
    INVALID_OAUTH_SIGNUP_TICKET(HttpStatus.BAD_REQUEST, "AUTH016",
            "가입 요청이 만료되었습니다. 카카오 로그인을 다시 진행해 주세요."),
    PASSWORD_ALREADY_SET(HttpStatus.CONFLICT, "AUTH017", "이미 비밀번호가 설정된 계정입니다."),
    ;

    private final HttpStatus status;
    private final String code;
    private final String message;
}
