package com.safedeal.domain.auth.dto;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.nio.charset.StandardCharsets;

public record PasswordResetConfirmRequest(
        @NotBlank String token,
        @NotBlank @Size(min = 8, max = 64)
        @Pattern(regexp = SignupRequest.PASSWORD_REGEX, message = SignupRequest.PASSWORD_MESSAGE) String newPassword
) {

    @AssertTrue(message = "비밀번호가 너무 깁니다. 한글은 한 글자가 3바이트로 계산됩니다.")
    public boolean isNewPasswordWithinBcryptLimit() {
        return newPassword == null
                || newPassword.getBytes(StandardCharsets.UTF_8).length <= SignupRequest.BCRYPT_MAX_BYTES;
    }
}
