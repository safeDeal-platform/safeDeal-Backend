package com.safedeal.domain.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;

public record PasswordResetRequest(
        @NotBlank @Email @jakarta.validation.constraints.Size(max = 255) String email
) {
}
