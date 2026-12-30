package com.safedeal.domain.auth.service;

import com.safedeal.domain.auth.client.KakaoOauthClient;
import com.safedeal.domain.auth.client.KakaoProfile;
import com.safedeal.domain.auth.entity.OauthAccount;
import com.safedeal.domain.auth.entity.OauthProvider;
import com.safedeal.domain.auth.exception.AuthErrorCode;
import com.safedeal.domain.auth.repository.OauthAccountRepository;
import com.safedeal.domain.auth.repository.OauthTicketStore;
import com.safedeal.domain.auth.repository.OauthTicketStore.SignupTicket;
import com.safedeal.domain.user.entity.User;
import com.safedeal.domain.user.repository.UserRepository;
import com.safedeal.global.exception.BusinessException;
import com.safedeal.global.exception.CommonErrorCode;
import com.safedeal.global.util.EmailNormalizer;
import com.safedeal.global.util.SecureToken;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class OauthCommandService {

    private static final OauthProvider PROVIDER = OauthProvider.KAKAO;
    private static final String ACCESS_DENIED = "access_denied";

    public static final Duration COOKIE_TTL = OauthTicketStore.TTL;

    private final TransactionTemplate transactionTemplate;
    private final KakaoOauthClient kakaoOauthClient;
    private final OauthTicketStore ticketStore;
    private final OauthAccountRepository oauthAccountRepository;
    private final UserRepository userRepository;
    private final AuthCommandService authCommandService;

    public record Start(String state, URI authorizeUri) {
    }

    public record CallbackResult(AuthTokens tokens, String signupTicket) {
    }

    public Start start() {
        String state = SecureToken.generate();
        ticketStore.saveState(state);
        return new Start(state, kakaoOauthClient.authorizeUri(state));
    }

    public CallbackResult callback(String code, String state, String stateCookie, String error) {
        if (state == null || stateCookie == null
                || !MessageDigest.isEqual(state.getBytes(StandardCharsets.UTF_8),
                        stateCookie.getBytes(StandardCharsets.UTF_8))
                || !ticketStore.consumeState(state)) {
            throw new BusinessException(AuthErrorCode.OAUTH_INVALID_STATE);
        }
        if (error != null) {
            throw new BusinessException(ACCESS_DENIED.equals(error)
                    ? AuthErrorCode.OAUTH_CANCELLED : AuthErrorCode.OAUTH_PROVIDER_FAILED);
        }
        if (code == null || code.isBlank()) {
            throw new BusinessException(AuthErrorCode.OAUTH_PROVIDER_FAILED);
        }

        KakaoProfile profile = kakaoOauthClient.fetchProfile(code);
        return transactionTemplate.execute(status -> resolveAccount(profile));
    }

    private CallbackResult resolveAccount(KakaoProfile profile) {
        String providerUserId = String.valueOf(profile.id());

        Optional<OauthAccount> linked = oauthAccountRepository.findByProviderAndProviderUserId(PROVIDER, providerUserId);
        if (linked.isPresent()) {
            User user = userRepository.findByIdAndDeletedAtIsNull(linked.get().getUserId())
                    .filter(User::isLoginAllowed)
                    .orElseThrow(() -> new BusinessException(AuthErrorCode.ACCOUNT_NOT_ACTIVE));
            return new CallbackResult(login(user), null);
        }

        String email = profile.verifiedEmail()
                .map(EmailNormalizer::normalize)
                .orElseThrow(() -> new BusinessException(AuthErrorCode.OAUTH_EMAIL_REQUIRED));

        Optional<User> sameEmail = userRepository.findByEmailAndDeletedAtIsNull(email);
        if (sameEmail.isPresent()) {
            if (!EmailNormalizer.normalize(sameEmail.get().getEmail()).equals(email)) {
                throw new BusinessException(AuthErrorCode.OAUTH_LINK_UNAVAILABLE);
            }
            return linkAndLogin(sameEmail.get(), providerUserId);
        }
        if (userRepository.existsByEmail(email)) {
            throw new BusinessException(AuthErrorCode.OAUTH_LINK_UNAVAILABLE);
        }

        String ticket = SecureToken.generate();
        ticketStore.saveSignupTicket(ticket, providerUserId, email);
        return new CallbackResult(null, ticket);
    }

    @Transactional
    public AuthTokens completeSignup(String ticket, String nickname) {
        if (ticket == null || ticket.isBlank()) {
            throw new BusinessException(AuthErrorCode.INVALID_OAUTH_SIGNUP_TICKET);
        }
        SignupTicket saved = ticketStore.findSignupTicket(ticket)
                .orElseThrow(() -> new BusinessException(AuthErrorCode.INVALID_OAUTH_SIGNUP_TICKET));

        if (userRepository.existsByNickname(nickname)) {
            throw new BusinessException(AuthErrorCode.DUPLICATE_NICKNAME);
        }
        if (userRepository.existsByEmail(saved.email())) {
            throw new BusinessException(AuthErrorCode.DUPLICATE_EMAIL);
        }

        User user;
        try {
            user = userRepository.saveAndFlush(User.createOauth(saved.email(), nickname));
            oauthAccountRepository.saveAndFlush(OauthAccount.link(user.getId(), PROVIDER, saved.providerUserId()));
        } catch (DataIntegrityViolationException e) {
            throw new BusinessException(CommonErrorCode.CONCURRENT_MODIFICATION);
        }
        if (!ticketStore.consumeSignupTicket(ticket)) {
            throw new BusinessException(AuthErrorCode.INVALID_OAUTH_SIGNUP_TICKET);
        }
        return login(user);
    }

    private CallbackResult linkAndLogin(User user, String providerUserId) {
        if (!user.isEmailVerified()) {
            throw new BusinessException(AuthErrorCode.OAUTH_LINK_UNAVAILABLE);
        }
        if (!user.isLoginAllowed()) {
            throw new BusinessException(AuthErrorCode.ACCOUNT_NOT_ACTIVE);
        }
        if (oauthAccountRepository.existsByUserIdAndProvider(user.getId(), PROVIDER)) {
            throw new BusinessException(AuthErrorCode.OAUTH_LINK_UNAVAILABLE);
        }
        try {
            oauthAccountRepository.saveAndFlush(OauthAccount.link(user.getId(), PROVIDER, providerUserId));
        } catch (DataIntegrityViolationException e) {
            throw new BusinessException(CommonErrorCode.CONCURRENT_MODIFICATION);
        }
        return new CallbackResult(login(user), null);
    }

    private AuthTokens login(User user) {
        user.markLoggedIn(Instant.now());
        return authCommandService.issueTokens(user);
    }
}
