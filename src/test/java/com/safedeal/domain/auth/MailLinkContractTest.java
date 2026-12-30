package com.safedeal.domain.auth;

import com.safedeal.domain.auth.entity.EmailVerificationToken;
import com.safedeal.domain.auth.entity.PasswordResetToken;
import com.safedeal.domain.auth.exception.AuthErrorCode;
import com.safedeal.domain.auth.repository.EmailVerificationTokenRepository;
import com.safedeal.domain.auth.repository.PasswordResetTokenRepository;
import com.safedeal.domain.auth.service.EmailVerificationService;
import com.safedeal.domain.auth.service.PasswordResetService;
import com.safedeal.domain.user.entity.User;
import com.safedeal.domain.user.repository.UserRepository;
import com.safedeal.global.exception.BusinessException;
import com.safedeal.global.mail.MailProperties;
import com.safedeal.global.security.JwtTokenProvider;
import com.safedeal.testsupport.IntegrationTestSupport;
import com.safedeal.testsupport.RecordingMailSender;
import com.safedeal.testsupport.RecordingMailSender.SentMail;
import jakarta.persistence.EntityManager;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Transactional
@AutoConfigureMockMvc
class MailLinkContractTest extends IntegrationTestSupport {

    private static final Instant FAR_FUTURE = Instant.parse("2100-01-01T00:00:00Z");
    private static final Instant USED_AT = Instant.parse("2026-11-20T00:00:00Z");

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    EntityManager entityManager;

    @Autowired
    EmailVerificationService emailVerificationService;

    @Autowired
    PasswordResetService passwordResetService;

    @Autowired
    EmailVerificationTokenRepository verificationTokens;

    @Autowired
    PasswordResetTokenRepository resetTokens;

    @Autowired
    UserRepository userRepository;

    @Autowired
    RecordingMailSender mailSender;

    @Autowired
    MailProperties mailProperties;

    @Test
    @DisplayName("이메일 인증 링크는 24시간 동안 쓸 수 있다 (AUTH-6, AUTH-M27)")
    void verificationLinkLivesOneDay() {
        User user = member();

        Instant before = Instant.now();
        emailVerificationService.sendVerificationMail(user);
        Instant after = Instant.now();

        assertThat(verificationTokens.findAll())
                .filteredOn(token -> token.getUserId().equals(user.getId()))
                .singleElement()
                .satisfies(token -> assertThat(token.getExpiresAt())
                        .isBetween(before.plus(Duration.ofHours(24)), after.plus(Duration.ofHours(24))));
    }

    @Test
    @DisplayName("비밀번호 재설정 링크는 계정을 통째로 넘길 수 있어 30분만 쓸 수 있다 (AUTH-7, AUTH-M30)")
    void resetLinkLivesThirtyMinutes() {
        User user = member();

        Instant before = Instant.now();
        passwordResetService.requestReset(user.getEmail(), "198.51.100.4");
        Instant after = Instant.now();

        assertThat(resetTokens.findAll())
                .filteredOn(token -> token.getUserId().equals(user.getId()))
                .singleElement()
                .satisfies(token -> assertThat(token.getExpiresAt())
                        .isBetween(before.plus(Duration.ofMinutes(30)), after.plus(Duration.ofMinutes(30))));
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @DisplayName("메일 링크는 설정해 둔 프런트 주소의 인증·재설정 화면을 가리킨다 (AUTH-6·AUTH-7)")
    void linksPointToFrontend() {
        User user = userRepository.save(User.createLocal("mail-address@safedeal.test", "hash", "링크주소회원"));
        try {
            emailVerificationService.sendVerificationMail(user);
            passwordResetService.requestReset(user.getEmail(), "198.51.100.5");

            assertThat(mailSender.sentTo(user.getEmail())).extracting(SentMail::body).satisfiesExactly(
                    body -> assertThat(body).contains(mailProperties.getBaseUrl() + "/auth/email/verify?token="),
                    body -> assertThat(body).contains(mailProperties.getBaseUrl() + "/auth/password/reset?token="));
        } finally {
            verificationTokens.deleteAllInBatch();
            resetTokens.deleteAllInBatch();
            userRepository.delete(user);
        }
    }

    @Test
    @DisplayName("인증을 마치면 회원이 이메일 인증 상태가 된다 (AUTH-6, AUTH-M29)")
    void verifyingMarksMemberVerified() {
        User user = member();
        verificationTokens.saveAndFlush(EmailVerificationToken.issue(
                user.getId(), JwtTokenProvider.hash("mail-link"), FAR_FUTURE));

        emailVerificationService.verify("mail-link");
        entityManager.flush();

        assertThat(jdbcTemplate.queryForObject(
                "SELECT email_verified FROM users WHERE id = ?", Boolean.class, user.getId())).isTrue();
    }

    @Test
    @DisplayName("탈퇴한 회원은 남은 링크로 인증할 수 없고(AUTH008) 새 링크도 받지 못한다(AUTH004) (AUTH-6, AUTH-M28)")
    void withdrawnMemberCannotVerify() {
        User user = member();
        verificationTokens.saveAndFlush(EmailVerificationToken.issue(
                user.getId(), JwtTokenProvider.hash("mail-link"), FAR_FUTURE));
        jdbcTemplate.update("UPDATE users SET deleted_at = NOW() WHERE id = ?", user.getId());
        entityManager.clear();

        assertRejected(() -> emailVerificationService.verify("mail-link"),
                AuthErrorCode.INVALID_EMAIL_VERIFICATION_TOKEN);
        assertRejected(() -> emailVerificationService.resendTo(user.getId()), AuthErrorCode.INVALID_TOKEN);
    }

    @Test
    @DisplayName("인증 토큰은 서버 기록에 남는 주소(쿼리)로는 받지 않고 본문으로만 받는다 (AUTH-6)")
    void verificationTokenIsReadOnlyFromBody() throws Exception {
        User user = member();
        verificationTokens.saveAndFlush(EmailVerificationToken.issue(
                user.getId(), JwtTokenProvider.hash("mail-link"), FAR_FUTURE));

        mockMvc.perform(post("/api/auth/email/verify").queryParam("token", "mail-link")
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("C001"));
    }

    @Test
    @DisplayName("링크를 쓴 것으로 표시할 때 수정 시각도 함께 바꾼다 (AUTH-6·AUTH-7)")
    void markingUsedAlsoTouchesUpdatedAt() {
        Long verification = verificationTokens.saveAndFlush(EmailVerificationToken.issue(42L, "a", FAR_FUTURE)).getId();
        Long reset = resetTokens.saveAndFlush(PasswordResetToken.issue(42L, "b", FAR_FUTURE)).getId();
        Long replaced = resetTokens.saveAndFlush(PasswordResetToken.issue(43L, "c", FAR_FUTURE)).getId();

        assertThat(verificationTokens.markUsed(verification, USED_AT)).isOne();
        assertThat(resetTokens.markUsed(reset, USED_AT)).isOne();
        assertThat(resetTokens.markAllUsedByUserId(43L, USED_AT)).isOne();
        entityManager.clear();

        assertThat(verificationTokens.findById(verification).orElseThrow())
                .returns(USED_AT, EmailVerificationToken::getUsedAt)
                .returns(USED_AT, EmailVerificationToken::getUpdatedAt);
        for (Long id : new Long[]{reset, replaced}) {
            assertThat(resetTokens.findById(id).orElseThrow())
                    .returns(USED_AT, PasswordResetToken::getUsedAt)
                    .returns(USED_AT, PasswordResetToken::getUpdatedAt);
        }
    }

    private User member() {
        return userRepository.saveAndFlush(User.createLocal("mail-link@safedeal.test", "hash", "링크계약회원"));
    }

    private static void assertRejected(ThrowingCallable call, AuthErrorCode expected) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(expected));
    }
}
