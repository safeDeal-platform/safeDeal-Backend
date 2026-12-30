package com.safedeal.domain.auth.dto;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.nio.charset.StandardCharsets;

public record SignupRequest(
        @NotBlank @Email @Size(max = 255) String email,
        @NotBlank @Size(min = 8, max = 64) @Pattern(regexp = PASSWORD_REGEX, message = PASSWORD_MESSAGE) String password,
        @NotBlank @Size(min = 2, max = 20) String nickname
) {

    static final String PASSWORD_REGEX = "(?s)^(?=.*[A-Za-z])(?=.*\\d)(?=.*\\p{Punct}).*$";
    static final String PASSWORD_MESSAGE = "비밀번호는 영문, 숫자, 특수문자를 모두 포함해야 합니다.";
    static final int BCRYPT_MAX_BYTES = 72;

    @AssertTrue(message = "비밀번호가 너무 깁니다. 한글은 한 글자가 3바이트로 계산됩니다.")
    public boolean isPasswordWithinBcryptLimit() {
        return password == null || password.getBytes(StandardCharsets.UTF_8).length <= BCRYPT_MAX_BYTES;
    }
}
