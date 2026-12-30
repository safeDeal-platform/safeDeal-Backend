package com.safedeal.domain.auth.dto;

import jakarta.validation.constraints.NotBlank;

public record EmailVerifyRequest(
        @NotBlank String token
) {
}
