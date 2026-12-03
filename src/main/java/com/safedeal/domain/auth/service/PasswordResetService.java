package com.safedeal.domain.auth.service;

import com.safedeal.domain.auth.entity.PasswordResetToken;
import com.safedeal.domain.auth.exception.AuthErrorCode;
import com.safedeal.domain.auth.repository.MailSendRateLimiter;
import com.safedeal.domain.auth.repository.PasswordResetTokenRepository;
import com.safedeal.domain.auth.repository.RefreshTokenStore;
import com.safedeal.domain.user.entity.User;
import com.safedeal.domain.user.repository.UserRepository;
import com.safedeal.global.exception.BusinessException;
import com.safedeal.global.mail.MailDispatch;
import com.safedeal.global.mail.MailProperties;
import com.safedeal.global.mail.MailSender;
import com.safedeal.global.security.JwtTokenProvider;
import com.safedeal.global.util.EmailNormalizer;
import com.safedeal.global.util.SecureToken;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * 비밀번호 찾기 (AUTH-7) — 재설정 링크 TTL 30분, 1회용. 이메일 인증(24시간)보다 짧게 두는
 * 이유는 이 링크 하나로 계정을 통째로 가져갈 수 있어서다.
 */
@Service
@RequiredArgsConstructor
public class PasswordResetService {

    private static final Duration TTL = Duration.ofMinutes(30);
    private static final String SUBJECT = "[SafeDeal] 비밀번호 재설정 안내";
    private static final String SETUP_SUBJECT = "[SafeDeal] 비밀번호 설정 안내";

    private final PasswordResetTokenRepository tokenRepository;
    private final MailSendRateLimiter mailSendRateLimiter;
    private final UserRepository userRepository;
    private final RefreshTokenStore refreshTokenStore;
    private final PasswordEncoder passwordEncoder;
    private final MailSender mailSender;
    private final MailProperties mailProperties;

    /**
     * 재설정 링크를 보낸다. 계정이 없거나 OAuth 전용이어도 예외 없이 항상 같은 200을 준다 —
     * 응답이 다르면 이 API가 가입 여부 조회기가 된다.
     *
     * OAuth 전용 계정에는 재설정 링크 대신 복구 안내를 메일 본문으로 보낸다 — 화면에 안내를
     * 띄우면 그 자체가 열거 정보가 된다(정책).
     *
     * 이메일은 들어오자마자 정규화한다(trim+소문자) — 레이트리밋 키와 계정 조회가 같은 문자열을
     * 봐야, 대소문자만 바꿔 한도를 우회하는 공격이 안 통한다. 미룬 것: 이미 저장된 이메일의 대소문자
     * 정리(D-17, #45), 악센트 변형(D-18, #46).
     */
    // READ COMMITTED — 기본(REPEATABLE READ)에서는 0행인 markAllUsedByUserId도 인덱스 틈(gap)을 잠가,
    // 토큰 없는 두 유저가 동시에 요청하면 서로의 INSERT를 막아 교착한다. 같은 유저끼리는 아래 유저 행 잠금이 직렬화한다.
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void requestReset(String email, String clientIp) {
        String normalizedEmail = EmailNormalizer.normalize(email);
        // 계정을 보기 전에 먼저 센다 — 존재하는 주소만 센다면 429 여부로 가입 여부가 드러난다.
        if (!mailSendRateLimiter.allowPasswordResetRequest(JwtTokenProvider.hash(normalizedEmail), clientIp)) {
            throw new BusinessException(AuthErrorCode.TOO_MANY_MAIL_REQUESTS);
        }
        // 존재 확인은 잠금 없이 하고, 있을 때만 id(PK)로 잠근다 — 가입 안 한 이메일로도 매번
        // 불리는 분기라 잠금은 실제 계정 행에만 건다.
        Optional<User> found = userRepository.findByEmailAndDeletedAtIsNull(normalizedEmail);
        if (found.isEmpty()) {
            return;
        }
        // 이 잠금이 아래 소진·발급 전체를 직렬화해, 같은 유저의 동시 요청에도 "최신 링크 1개"를 지킨다.
        User user = userRepository.findForPasswordResetUpdate(found.get().getId()).orElse(null);
        if (user == null) {
            return;
        }

        if (!user.hasPassword()) {
            MailDispatch.afterCommit(mailSender, user.getEmail(), SUBJECT,
                    "이 계정은 소셜 로그인(구글/카카오)으로 만들어져 재설정할 비밀번호가 없습니다.\n"
                            + "가입에 사용한 소셜 계정으로 로그인해 주세요.\n"
                            + mailProperties.getBaseUrl() + "/login");
            return;
        }

        String link = issueLink(user);
        // 커밋 후 발송 — 토큰 행이 롤백되면 열리지 않는 링크를 보내는 셈이 된다.
        MailDispatch.afterCommit(mailSender, user.getEmail(), SUBJECT,
                "아래 링크에서 새 비밀번호를 설정해 주세요. 링크는 30분 동안 유효합니다.\n"
                        + "새 링크를 요청하면 이전 링크는 사용할 수 없습니다.\n" + link);
    }

    /**
     * 소셜 가입 계정의 비밀번호 설정 링크 요청. 로그인만으로 바로 설정하게 하지 않고 메일 링크를
     * 거친다 — 탈취한 access 토큰만으로 비밀번호를 걸어 계정을 가져가지 못하게 메일함 접근까지 요구한다.
     * 링크는 재설정과 같은 토큰·화면을 쓰고, 호출 제한은 계정 단위로 따로 센다(재설정 요청과 나누지 않는다).
     */
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void requestSetup(Long userId, String clientIp) {
        // 한도는 잠금 전에 센다 — Redis가 느려져도 유저 행을 붙잡고 기다리지 않게. 키가 userId뿐이라 조회가 필요 없다.
        if (!mailSendRateLimiter.allowPasswordSetupRequest(userId)) {
            throw new BusinessException(AuthErrorCode.TOO_MANY_MAIL_REQUESTS);
        }
        // 엔티티 조회는 잠금 조회로 처음 한다 — 잠금 전에 엔티티를 읽어 두면 영속성 컨텍스트가 그 옛 값을 돌려줘,
        // 잠금을 기다리는 사이 다른 탭에서 설정이 끝난 것을 못 본다. 이 잠금이 "최신 링크 1개"도 지킨다.
        User user = userRepository.findForPasswordResetUpdate(userId)
                .orElseThrow(() -> new BusinessException(AuthErrorCode.INVALID_TOKEN));
        if (user.hasPassword()) {
            throw new BusinessException(AuthErrorCode.PASSWORD_ALREADY_SET);
        }

        String link = issueLink(user);
        MailDispatch.afterCommit(mailSender, user.getEmail(), SETUP_SUBJECT,
                "아래 링크에서 비밀번호를 설정해 주세요. 링크는 30분 동안 유효합니다.\n"
                        + "설정하면 카카오 로그인과 함께 이메일·비밀번호로도 로그인할 수 있습니다.\n"
                        + "본인이 요청하지 않았다면 이 메일을 무시해 주세요.\n" + link);
    }

    // 새 링크를 만들기 전에 옛 미사용 링크를 전부 소진한다(D-15) — save보다 먼저 와야
    // 방금 만든 새 토큰이 스스로 걸리지 않는다. 호출하는 쪽이 유저 행 잠금을 잡고 있어야 한다.
    private String issueLink(User user) {
        Instant now = Instant.now();
        tokenRepository.markAllUsedByUserId(user.getId(), now);

        String rawToken = SecureToken.generate();
        tokenRepository.save(PasswordResetToken.issue(
                user.getId(), JwtTokenProvider.hash(rawToken), now.plus(TTL)));
        return mailProperties.getBaseUrl() + "/auth/password/reset?token=" + rawToken;
    }

    /**
     * 새 비밀번호를 설정하고 해당 유저의 refresh 토큰을 전부 무효화한다. 기존 access 토큰은
     * 만료 전까지 유효할 수 있다. 비밀번호가 없는 계정도 받는다 — 그런 계정의 토큰은 로그인한
     * 본인의 {@link #requestSetup}으로만 발급된다(로그인 없는 requestReset은 발급하지 않는다).
     */
    @Transactional
    public void resetPassword(String rawToken, String newPassword) {
        Instant now = Instant.now();
        PasswordResetToken token = tokenRepository.findByTokenHash(JwtTokenProvider.hash(rawToken))
                .filter(candidate -> candidate.isUsable(now))
                .orElseThrow(() -> new BusinessException(AuthErrorCode.INVALID_PASSWORD_RESET_TOKEN));

        // bcrypt는 느려서 유저 행을 잠그기 전에 계산한다.
        String encoded = passwordEncoder.encode(newPassword);

        // requestReset과 같은 순서(유저 행 → 토큰)로 잠가, 서로 상대 잠금을 기다리는 교착을 막는다.
        User user = userRepository.findForPasswordResetUpdate(token.getUserId())
                .orElseThrow(() -> new BusinessException(AuthErrorCode.INVALID_PASSWORD_RESET_TOKEN));

        // 1회용 판정은 조건부 UPDATE가 한다 — 동시에 두 번 제출해도 영향 행이 1인 요청만 통과한다.
        // 잠금을 기다리는 사이 만료됐을 수 있어 지금 시각으로 다시 본다.
        if (tokenRepository.markUsed(token.getId(), Instant.now()) != 1) {
            throw new BusinessException(AuthErrorCode.INVALID_PASSWORD_RESET_TOKEN);
        }
        user.changePassword(encoded);
        refreshTokenStore.revokeAll(user.getId());
    }
}
