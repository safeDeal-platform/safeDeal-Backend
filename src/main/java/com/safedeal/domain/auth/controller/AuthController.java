package com.safedeal.domain.auth.controller;

import com.safedeal.domain.auth.dto.EmailVerifyRequest;
import com.safedeal.domain.auth.dto.LoginRequest;
import com.safedeal.domain.auth.dto.OauthSignupRequest;
import com.safedeal.domain.auth.dto.PasswordResetConfirmRequest;
import com.safedeal.domain.auth.dto.PasswordResetRequest;
import com.safedeal.domain.auth.dto.AuthResponse;
import com.safedeal.domain.auth.dto.SignupRequest;
import com.safedeal.domain.auth.dto.TokenResponse;
import com.safedeal.domain.auth.exception.AuthErrorCode;
import com.safedeal.domain.auth.client.KakaoOauthProperties;
import com.safedeal.domain.auth.service.AuthCommandService;
import com.safedeal.domain.auth.service.OauthCommandService;
import com.safedeal.domain.auth.service.OauthCommandService.CallbackResult;
import com.safedeal.domain.auth.service.EmailVerificationService;
import com.safedeal.domain.auth.service.PasswordResetService;
import com.safedeal.domain.auth.service.AuthTokens;
import com.safedeal.global.exception.BusinessException;
import com.safedeal.global.exception.CommonErrorCode;
import com.safedeal.global.security.AuthenticatedUser;
import com.safedeal.global.response.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;

@Slf4j
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private static final String REFRESH_COOKIE = "refreshToken";
    private static final String COOKIE_PATH = "/api/auth";
    private static final String BEARER_PREFIX = "Bearer ";

    private static final String OAUTH_STATE_COOKIE = "oauthState";
    private static final String OAUTH_SIGNUP_COOKIE = "oauthSignup";
    private static final String OAUTH_COOKIE_PATH = "/api/auth/oauth";

    private final AuthCommandService authCommandService;
    private final EmailVerificationService emailVerificationService;
    private final PasswordResetService passwordResetService;
    private final OauthCommandService oauthCommandService;
    private final KakaoOauthProperties kakaoOauthProperties;

    @PostMapping("/signup")
    public ResponseEntity<ApiResponse<AuthResponse>> signup(@Valid @RequestBody SignupRequest request,
                                                             HttpServletRequest servletRequest) {
        AuthTokens tokens = authCommandService.signup(request, clientIp(servletRequest));
        return ResponseEntity.status(HttpStatus.CREATED)
                .header(HttpHeaders.SET_COOKIE, refreshCookie(tokens).toString())
                .body(ApiResponse.success(AuthResponse.from(tokens)));
    }

    @PostMapping("/login")
    public ResponseEntity<ApiResponse<AuthResponse>> login(@Valid @RequestBody LoginRequest request,
                                                            HttpServletRequest servletRequest) {
        AuthTokens tokens = authCommandService.login(request, clientIp(servletRequest));
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, refreshCookie(tokens).toString())
                .body(ApiResponse.success(AuthResponse.from(tokens)));
    }

    @PostMapping("/reissue")
    public ResponseEntity<ApiResponse<TokenResponse>> reissue(
            @CookieValue(name = REFRESH_COOKIE, required = false) String refreshToken) {
        if (refreshToken == null || refreshToken.isBlank()) {
            throw new BusinessException(AuthErrorCode.REFRESH_TOKEN_MISSING);
        }
        AuthTokens tokens = authCommandService.reissue(refreshToken);
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, refreshCookie(tokens).toString())
                .body(ApiResponse.success(TokenResponse.from(tokens.access())));
    }

    @PostMapping("/logout")
    public ResponseEntity<ApiResponse<Void>> logout(
            @CookieValue(name = REFRESH_COOKIE, required = false) String refreshToken,
            HttpServletRequest servletRequest) {
        authCommandService.logout(bearerToken(servletRequest), refreshToken);
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, expiredRefreshCookie().toString())
                .body(ApiResponse.success());
    }

    @PostMapping("/email/verify")
    public ResponseEntity<ApiResponse<Void>> verifyEmail(@Valid @RequestBody EmailVerifyRequest request) {
        emailVerificationService.verify(request.token());
        return ResponseEntity.ok(ApiResponse.success());
    }

    @PostMapping("/email/verify/resend")
    public ResponseEntity<ApiResponse<Void>> resendVerificationMail(
            @AuthenticationPrincipal AuthenticatedUser principal) {
        emailVerificationService.resendTo(principal.userId());
        return ResponseEntity.ok(ApiResponse.success());
    }

    @PostMapping("/password/reset-request")
    public ResponseEntity<ApiResponse<Void>> requestPasswordReset(
            @Valid @RequestBody PasswordResetRequest request, HttpServletRequest servletRequest) {
        passwordResetService.requestReset(request.email(), clientIp(servletRequest));
        return ResponseEntity.ok(ApiResponse.success());
    }

    @PostMapping("/password/setup-request")
    public ResponseEntity<ApiResponse<Void>> requestPasswordSetup(
            @AuthenticationPrincipal AuthenticatedUser principal) {
        passwordResetService.requestSetup(principal.userId());
        return ResponseEntity.ok(ApiResponse.success());
    }

    @PostMapping("/password/reset")
    public ResponseEntity<ApiResponse<Void>> resetPassword(
            @Valid @RequestBody PasswordResetConfirmRequest request) {
        passwordResetService.resetPassword(request.token(), request.newPassword());
        return ResponseEntity.ok(ApiResponse.success());
    }

    @GetMapping("/oauth/kakao")
    public ResponseEntity<Void> startKakaoLogin() {
        OauthCommandService.Start start;
        try {
            start = oauthCommandService.start();
        } catch (RuntimeException e) {
            log.error("카카오 로그인 시작 중 예상하지 못한 오류", e);
            return redirectToFrontend("error", CommonErrorCode.INTERNAL_ERROR.getCode());
        }
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(start.authorizeUri())
                .header(HttpHeaders.SET_COOKIE,
                        oauthCookie(OAUTH_STATE_COOKIE, start.state(), OauthCommandService.COOKIE_TTL).toString())
                .build();
    }

    @GetMapping("/oauth/kakao/callback")
    public ResponseEntity<Void> kakaoCallback(
            @RequestParam(required = false) String code,
            @RequestParam(required = false) String state,
            @RequestParam(required = false) String error,
            @CookieValue(name = OAUTH_STATE_COOKIE, required = false) String stateCookie) {
        String clearState = oauthCookie(OAUTH_STATE_COOKIE, "", Duration.ZERO).toString();
        try {
            CallbackResult result = oauthCommandService.callback(code, state, stateCookie, error);
            if (result.tokens() != null) {
                return redirectToFrontend("result", "login", clearState, refreshCookie(result.tokens()).toString());
            }
            return redirectToFrontend("result", "signup", clearState,
                    oauthCookie(OAUTH_SIGNUP_COOKIE, result.signupTicket(), OauthCommandService.COOKIE_TTL).toString());
        } catch (BusinessException e) {
            return redirectToFrontend("error", e.getErrorCode().getCode(), clearState);
        } catch (RuntimeException e) {
            log.error("카카오 콜백 처리 중 예상하지 못한 오류", e);
            return redirectToFrontend("error", CommonErrorCode.INTERNAL_ERROR.getCode(), clearState);
        }
    }

    @PostMapping("/oauth/kakao/signup")
    public ResponseEntity<ApiResponse<AuthResponse>> completeKakaoSignup(
            @Valid @RequestBody OauthSignupRequest request,
            @CookieValue(name = OAUTH_SIGNUP_COOKIE, required = false) String ticket) {
        AuthTokens tokens = oauthCommandService.completeSignup(ticket, request.nickname());
        return ResponseEntity.status(HttpStatus.CREATED)
                .header(HttpHeaders.SET_COOKIE,
                        refreshCookie(tokens).toString(),
                        oauthCookie(OAUTH_SIGNUP_COOKIE, "", Duration.ZERO).toString())
                .body(ApiResponse.success(AuthResponse.from(tokens)));
    }

    private ResponseEntity<Void> redirectToFrontend(String key, String value, String... cookies) {
        URI target = UriComponentsBuilder.fromUriString(kakaoOauthProperties.getFrontendCallbackUrl())
                .queryParam(key, value)
                .encode()
                .build()
                .toUri();
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(target)
                .header(HttpHeaders.SET_COOKIE, cookies)
                .build();
    }

    private ResponseCookie oauthCookie(String name, String value, Duration maxAge) {
        return ResponseCookie.from(name, value)
                .httpOnly(true)
                .secure(true)
                .sameSite("Lax")
                .path(OAUTH_COOKIE_PATH)
                .maxAge(maxAge)
                .build();
    }

    private ResponseCookie refreshCookie(AuthTokens tokens) {
        Duration maxAge = Duration.between(Instant.now(), tokens.refresh().expiresAt());
        return baseCookie(tokens.refresh().value(), maxAge.isNegative() ? Duration.ZERO : maxAge);
    }

    private ResponseCookie expiredRefreshCookie() {
        return baseCookie("", Duration.ZERO);
    }

    private ResponseCookie baseCookie(String value, Duration maxAge) {
        return ResponseCookie.from(REFRESH_COOKIE, value)
                .httpOnly(true)
                .secure(true)
                .sameSite("Lax")
                .path(COOKIE_PATH)
                .maxAge(maxAge)
                .build();
    }

    private String bearerToken(HttpServletRequest request) {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header == null || !header.startsWith(BEARER_PREFIX)) {
            return null;
        }
        return header.substring(BEARER_PREFIX.length()).trim();
    }

    private String clientIp(HttpServletRequest request) {
        return request.getRemoteAddr();
    }
}
