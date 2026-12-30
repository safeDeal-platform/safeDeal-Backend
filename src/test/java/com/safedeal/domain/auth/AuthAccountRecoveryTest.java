package com.safedeal.domain.auth;

import com.safedeal.domain.auth.entity.EmailVerificationToken;
import com.safedeal.domain.auth.entity.PasswordResetToken;
import com.safedeal.domain.auth.repository.EmailVerificationTokenRepository;
import com.safedeal.domain.auth.repository.PasswordResetTokenRepository;
import com.safedeal.domain.user.repository.UserRepository;
import com.safedeal.global.security.JwtTokenProvider;
import com.safedeal.global.util.SecureToken;
import com.safedeal.testsupport.RecordingMailSender;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockCookie;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"local", "test"})
@Testcontainers
class AuthAccountRecoveryTest {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0.36");

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.2-alpine")
            .withExposedPorts(6379);

    @DynamicPropertySource
    static void infra(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @Autowired
    MockMvc mockMvc;

    @Autowired
    ObjectMapper objectMapper;

    @Autowired
    RecordingMailSender mailSender;

    @Autowired
    UserRepository userRepository;

    @Autowired
    EmailVerificationTokenRepository emailVerificationTokenRepository;

    @Autowired
    PasswordResetTokenRepository passwordResetTokenRepository;

    @Autowired
    StringRedisTemplate redisTemplate;

    @Autowired
    org.springframework.jdbc.core.JdbcTemplate jdbc;

    private static final Instant LONG_AGO = Instant.parse("2026-01-01T00:00:00Z");

    private static int sequence = 0;

    private static String unique(String prefix) {
        return prefix + (++sequence);
    }

    @BeforeEach
    void resetMailboxAndRateLimits() {
        mailSender.clear();
        Set<String> keys = redisTemplate.keys("auth:mail-rate:v1:*");
        if (keys != null && !keys.isEmpty()) {
            redisTemplate.delete(keys);
        }
    }

    private MvcResult signup(String email, String nickname) throws Exception {
        return mockMvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"password123!","nickname":"%s"}
                                """.formatted(email, nickname)))
                .andExpect(status().isCreated())
                .andReturn();
    }

    private String accessTokenOf(MvcResult result) throws Exception {
        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        return body.path("data").path("accessToken").asText();
    }

    private ResultActions verify(String token) throws Exception {
        return mockMvc.perform(post("/api/auth/email/verify")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"token":"%s"}
                        """.formatted(token)));
    }

    private ResultActions resetRequest(String email) throws Exception {
        return mockMvc.perform(post("/api/auth/password/reset-request")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"email":"%s"}
                        """.formatted(email)));
    }

    private ResultActions reset(String token, String newPassword) throws Exception {
        return mockMvc.perform(post("/api/auth/password/reset")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"token":"%s","newPassword":"%s"}
                        """.formatted(token, newPassword)));
    }

    private ResultActions login(String email, String password) throws Exception {
        return mockMvc.perform(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"email":"%s","password":"%s"}
                        """.formatted(email, password)));
    }

    @Test
    @DisplayName("가입하면 인증 메일이 나가고, 링크의 토큰으로 인증을 완료할 수 있다 (AUTH-6-TC001)")
    void signupSendsVerificationMailAndTokenVerifies() throws Exception {
        String email = unique("verify") + "@test.com";
        signup(email, unique("인증"));

        assertThat(mailSender.sentTo(email)).hasSize(1);
        verify(mailSender.tokenFromLastMailTo(email)).andExpect(status().isOk());
    }

    @Test
    @DisplayName("인증 토큰은 1회용이라 같은 링크를 두 번 쓰면 거부된다 (AUTH-6-TC002)")
    void verificationTokenIsSingleUse() throws Exception {
        String email = unique("once") + "@test.com";
        signup(email, unique("일회용"));
        String token = mailSender.tokenFromLastMailTo(email);

        verify(token).andExpect(status().isOk());
        verify(token)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("AUTH008"));
    }

    @Test
    @DisplayName("이미 쓴 토큰과 없는 토큰은 완전히 같은 응답을 준다 (존재 여부를 흘리지 않는다) (AUTH-6-TC004)")
    void usedAndUnknownTokensAreIndistinguishable() throws Exception {
        String email = unique("opaque") + "@test.com";
        signup(email, unique("불투명"));
        String token = mailSender.tokenFromLastMailTo(email);
        verify(token).andExpect(status().isOk());

        String used = verify(token).andReturn().getResponse().getContentAsString();
        String unknown = verify("this-token-never-existed").andReturn().getResponse().getContentAsString();

        JsonNode a = objectMapper.readTree(used).path("error");
        JsonNode b = objectMapper.readTree(unknown).path("error");
        assertThat(a.path("code").asText()).isEqualTo(b.path("code").asText()).isEqualTo("AUTH008");
        assertThat(a.path("message").asText()).isEqualTo(b.path("message").asText());
    }

    @Test
    @DisplayName("재발송은 로그인해야 쓸 수 있고, 이미 인증된 계정에는 새 링크를 만들지 않는다 (AUTH-6-TC005)")
    void resendRequiresLoginAndSkipsVerifiedAccounts() throws Exception {
        mockMvc.perform(post("/api/auth/email/verify/resend"))
                .andExpect(status().isUnauthorized());

        String email = unique("resend") + "@test.com";
        MvcResult signedUp = signup(email, unique("재발송"));
        String access = accessTokenOf(signedUp);

        mockMvc.perform(post("/api/auth/email/verify/resend")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + access))
                .andExpect(status().isOk());
        assertThat(mailSender.sentTo(email)).hasSize(2);

        verify(mailSender.tokenFromLastMailTo(email)).andExpect(status().isOk());
        mockMvc.perform(post("/api/auth/email/verify/resend")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + access))
                .andExpect(status().isOk());
        assertThat(mailSender.sentTo(email)).hasSize(2);
    }

    @Test
    @DisplayName("재설정 링크로 새 비밀번호를 설정하면 새 것으로만 로그인된다 (AUTH-7-TC001)")
    void passwordResetChangesPassword() throws Exception {
        String email = unique("reset") + "@test.com";
        signup(email, unique("재설정"));
        mailSender.clear();

        resetRequest(email).andExpect(status().isOk());
        reset(mailSender.tokenFromLastMailTo(email), "new-password-1234!").andExpect(status().isOk());

        login(email, "new-password-1234!").andExpect(status().isOk());
        login(email, "password123!")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("AUTH003"));
    }

    @Test
    @DisplayName("비밀번호를 재설정하면 기존 refresh가 전부 끊긴다 (AUTH-7-TC006)")
    void passwordResetRevokesExistingSessions() throws Exception {
        String email = unique("revoke") + "@test.com";
        MvcResult signedUp = signup(email, unique("세션"));
        MockCookie refresh = (MockCookie) signedUp.getResponse().getCookie("refreshToken");
        assertThat(refresh).isNotNull();
        mailSender.clear();

        resetRequest(email).andExpect(status().isOk());
        reset(mailSender.tokenFromLastMailTo(email), "new-password-1234!").andExpect(status().isOk());

        mockMvc.perform(post("/api/auth/reissue").cookie(refresh))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("재설정 토큰도 1회용이고, 두 번째 시도는 실제로 무시된다 (AUTH-7-TC002)")
    void resetTokenIsSingleUse() throws Exception {
        String email = unique("reset-once") + "@test.com";
        signup(email, unique("한번만"));
        mailSender.clear();

        resetRequest(email).andExpect(status().isOk());
        String token = mailSender.tokenFromLastMailTo(email);

        reset(token, "new-password-1234!").andExpect(status().isOk());
        reset(token, "another-password-5678")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("AUTH009"));

        login(email, "new-password-1234!").andExpect(status().isOk());
    }

    @Test
    @DisplayName("가입되지 않은 이메일로 재설정을 요청해도 응답이 같고 메일은 나가지 않는다 (AUTH-7-TC011)")
    void resetRequestDoesNotRevealWhetherAccountExists() throws Exception {
        String registered = unique("known") + "@test.com";
        String unregistered = unique("unknown") + "@test.com";
        signup(registered, unique("가입됨"));
        mailSender.clear();

        String forRegistered = resetRequest(registered)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String forUnregistered = resetRequest(unregistered)
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

        assertThat(forRegistered).isEqualTo(forUnregistered);
        assertThat(mailSender.sentTo(registered)).hasSize(1);
        assertThat(mailSender.sentTo(unregistered)).isEmpty();
    }

    @Test
    @DisplayName("소셜 전용 계정은 로그인 후 설정 링크를 받아 비밀번호를 만들고, 이후 비밀번호로도 로그인된다 (AUTH-7)")
    void oauthOnlyAccountSetsPasswordViaMailLink() throws Exception {
        mockMvc.perform(post("/api/auth/password/setup-request"))
                .andExpect(status().isUnauthorized());

        String email = unique("setup") + "@test.com";
        String access = accessTokenOf(signup(email, unique("설정")));
        jdbc.update("update users set password_hash = null where email = ?", email);
        mailSender.clear();

        mockMvc.perform(post("/api/auth/password/setup-request")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + access))
                .andExpect(status().isOk());
        reset(mailSender.tokenFromLastMailTo(email), "new-password-1234!").andExpect(status().isOk());

        login(email, "new-password-1234!").andExpect(status().isOk());
        mockMvc.perform(post("/api/auth/password/setup-request")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + access))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("AUTH017"));
    }

    @Test
    @DisplayName("재요청하면 옛 재설정 링크는 쓸 수 없고, 비밀번호도 그대로다 (AUTH-7-TC010)")
    void newResetRequestInvalidatesPreviousLink() throws Exception {
        String email = unique("invalidate") + "@test.com";
        signup(email, unique("무효화"));
        mailSender.clear();

        resetRequest(email).andExpect(status().isOk());
        String firstToken = mailSender.tokenFromLastMailTo(email);
        resetRequest(email).andExpect(status().isOk());

        reset(firstToken, "new-password-1234!")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("AUTH009"));
        login(email, "password123!").andExpect(status().isOk());
    }

    @Test
    @DisplayName("재요청해도 가장 최근 링크는 그대로 쓸 수 있다 (저장 순서 회귀 방지) (AUTH-7-TC007)")
    void latestResetLinkStillWorksAfterReissue() throws Exception {
        String email = unique("latest") + "@test.com";
        signup(email, unique("최신링크"));
        mailSender.clear();

        resetRequest(email).andExpect(status().isOk());
        resetRequest(email).andExpect(status().isOk());
        String secondToken = mailSender.tokenFromLastMailTo(email);

        reset(secondToken, "new-password-1234!").andExpect(status().isOk());
        login(email, "new-password-1234!").andExpect(status().isOk());
    }

    @Test
    @DisplayName("무효화는 요청한 유저 범위에만 적용되고 다른 유저의 링크는 건드리지 않는다 (AUTH-7-TC008)")
    void resetInvalidationIsScopedToRequestingUser() throws Exception {
        String emailA = unique("scope-a") + "@test.com";
        String emailB = unique("scope-b") + "@test.com";
        signup(emailA, unique("A유저"));
        signup(emailB, unique("B유저"));
        mailSender.clear();

        resetRequest(emailB).andExpect(status().isOk());
        String tokenB = mailSender.tokenFromLastMailTo(emailB);
        resetRequest(emailA).andExpect(status().isOk());

        reset(tokenB, "new-password-1234!").andExpect(status().isOk());
        login(emailB, "new-password-1234!").andExpect(status().isOk());
    }

    @Test
    @DisplayName("재설정 메일 본문에 이전 링크가 무효화된다는 안내가 들어가고, 토큰 추출도 그대로 된다 (AUTH-7-TC009)")
    void resetMailWarnsThatOlderLinksExpire() throws Exception {
        String email = unique("warn") + "@test.com";
        signup(email, unique("안내문구"));
        mailSender.clear();

        resetRequest(email).andExpect(status().isOk());

        assertThat(mailSender.lastTo(email).orElseThrow().body())
                .contains("이전 링크는 사용할 수 없습니다");
        reset(mailSender.tokenFromLastMailTo(email), "new-password-1234!").andExpect(status().isOk());
    }

    @Test
    @DisplayName("대소문자만 바꿔 재설정을 요청해도 같은 계정으로 취급해 한도를 공유한다 (AUTH-7-TC014)")
    void resetRateLimitIgnoresEmailCase() throws Exception {
        String email = unique("case") + "@test.com";
        signup(email, unique("대소문자"));
        mailSender.clear();
        String upper = email.toUpperCase(Locale.ROOT);

        resetRequest(email).andExpect(status().isOk());
        resetRequest(upper).andExpect(status().isOk());
        resetRequest(email).andExpect(status().isOk());
        resetRequest(upper)
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error.code").value("AUTH010"));

        assertThat(mailSender.sentTo(email)).hasSize(3);
    }

    @Test
    @DisplayName("가입 시 이메일은 소문자로 저장되고, 인증 메일도 그 주소로 간다 (AUTH-1-TC003)")
    void signupStoresLowerCasedEmail() throws Exception {
        String normalized = unique("casemix") + "@test.com";
        String mixedCase = normalized.substring(0, normalized.indexOf('@')).toUpperCase(Locale.ROOT) + "@Test.com";

        signup(mixedCase, unique("대소문자가입"));

        assertThat(userRepository.findByEmailAndDeletedAtIsNull(normalized).orElseThrow().getEmail())
                .isEqualTo(normalized);
        assertThat(mailSender.sentTo(normalized)).hasSize(1);
    }

    private String issueExpiredVerificationToken(String email) {
        Long userId = userRepository.findByEmailAndDeletedAtIsNull(email).orElseThrow().getId();
        String raw = SecureToken.generate();
        emailVerificationTokenRepository.save(EmailVerificationToken.issue(
                userId, JwtTokenProvider.hash(raw), LONG_AGO));
        return raw;
    }

    private String issueExpiredResetToken(String email) {
        Long userId = userRepository.findByEmailAndDeletedAtIsNull(email).orElseThrow().getId();
        String raw = SecureToken.generate();
        passwordResetTokenRepository.save(PasswordResetToken.issue(
                userId, JwtTokenProvider.hash(raw), LONG_AGO));
        return raw;
    }

    @Test
    @DisplayName("만료된 인증 토큰은 거부된다 (AUTH-6-TC003)")
    void expiredVerificationTokenIsRejected() throws Exception {
        String email = unique("expired-verify") + "@test.com";
        signup(email, unique("만료인증"));

        verify(issueExpiredVerificationToken(email))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("AUTH008"));
    }

    @Test
    @DisplayName("만료된 재설정 토큰은 거부되고 비밀번호도 그대로다 (AUTH-7-TC004)")
    void expiredResetTokenIsRejected() throws Exception {
        String email = unique("expired-reset") + "@test.com";
        signup(email, unique("만료재설정"));

        reset(issueExpiredResetToken(email), "new-password-1234!")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("AUTH009"));

        login(email, "password123!").andExpect(status().isOk());
    }

    @Test
    @DisplayName("재설정 요청은 주소당 시간당 3통까지고, 넘으면 AUTH010 (AUTH-7-TC012)")
    void resetRequestIsRateLimitedPerAddress() throws Exception {
        String email = unique("flood") + "@test.com";
        signup(email, unique("폭주"));
        mailSender.clear();

        for (int attempt = 1; attempt <= 3; attempt++) {
            resetRequest(email).andExpect(status().isOk());
        }
        resetRequest(email)
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error.code").value("AUTH010"));

        assertThat(mailSender.sentTo(email)).hasSize(3);
    }

    @Test
    @DisplayName("재설정 요청은 주소를 바꿔 가며 보내도 IP당 시간당 20번까지다 (AUTH-7, AUTH-M31)")
    void resetRequestIsRateLimitedPerIp() throws Exception {
        for (int attempt = 1; attempt <= 20; attempt++) {
            resetRequest(unique("ip-flood") + "@test.com").andExpect(status().isOk());
        }

        resetRequest(unique("ip-flood") + "@test.com")
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error.code").value("AUTH010"));
    }

    @Test
    @DisplayName("메일 발송 횟수는 이메일 원문 대신 해시로, 한 시간 동안만 기억한다 (AUTH-7)")
    void mailCounterHoldsHashedEmailForOneHour() throws Exception {
        String email = unique("counter-key") + "@test.com";
        String counterKey = "auth:mail-rate:v1:reset:addr:" + JwtTokenProvider.hash(email);

        resetRequest(email).andExpect(status().isOk());

        assertThat(redisTemplate.opsForValue().get(counterKey)).isEqualTo("1");
        assertThat(redisTemplate.getExpire(counterKey, TimeUnit.SECONDS)).isBetween(3590L, 3600L);
        assertThat(redisTemplate.keys("*" + email + "*")).isEmpty();
    }

    @Test
    @DisplayName("가입되지 않은 주소도 똑같이 제한된다 (429 여부로 가입을 알 수 없다) (AUTH-7-TC013)")
    void rateLimitDoesNotRevealWhetherAccountExists() throws Exception {
        String registered = unique("limited-known") + "@test.com";
        String unregistered = unique("limited-unknown") + "@test.com";
        signup(registered, unique("있는계정"));
        mailSender.clear();

        for (int attempt = 1; attempt <= 3; attempt++) {
            resetRequest(registered).andExpect(status().isOk());
            resetRequest(unregistered).andExpect(status().isOk());
        }

        String forRegistered = resetRequest(registered)
                .andExpect(status().isTooManyRequests()).andReturn().getResponse().getContentAsString();
        String forUnregistered = resetRequest(unregistered)
                .andExpect(status().isTooManyRequests()).andReturn().getResponse().getContentAsString();
        assertThat(objectMapper.readTree(forRegistered).path("error").path("code").asText())
                .isEqualTo(objectMapper.readTree(forUnregistered).path("error").path("code").asText());
    }

    @Test
    @DisplayName("인증 메일 재발송도 계정당 시간당 3통까지다 (AUTH-6-TC006)")
    void verificationResendIsRateLimited() throws Exception {
        String email = unique("resend-limit") + "@test.com";
        MvcResult signedUp = signup(email, unique("재발송제한"));
        String access = accessTokenOf(signedUp);
        mailSender.clear();

        for (int attempt = 1; attempt <= 3; attempt++) {
            mockMvc.perform(post("/api/auth/email/verify/resend")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + access))
                    .andExpect(status().isOk());
        }
        mockMvc.perform(post("/api/auth/email/verify/resend")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + access))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error.code").value("AUTH010"));

        assertThat(mailSender.sentTo(email)).hasSize(3);
    }

    @Test
    @DisplayName("회원가입은 IP당 시간당 20회까지고, 넘으면 AUTH010이며 계정도 메일도 만들지 않는다 (AUTH-1-TC006)")
    void signupIsRateLimitedPerIp() throws Exception {
        String floodingIp = "203.0.113.10";
        String registered = unique("signup-flood") + "@test.com";
        signupFrom(floodingIp, registered, unique("가입폭주")).andExpect(status().isCreated());
        for (int attempt = 2; attempt <= 20; attempt++) {
            signupFrom(floodingIp, unique("signup-flood") + "@test.com", unique("가입폭주"))
                    .andExpect(status().isCreated());
        }

        signupFrom(floodingIp, registered, unique("중복시도"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error.code").value("AUTH010"));

        mockMvc.perform(post("/api/auth/signup")
                        .with(request -> {
                            request.setRemoteAddr(floodingIp);
                            return request;
                        })
                        .header("X-Forwarded-For", "198.51.100.7")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"password123!","nickname":"%s"}
                                """.formatted(unique("signup-xff") + "@test.com", unique("헤더우회"))))
                .andExpect(status().isTooManyRequests());

        String blocked = unique("signup-blocked") + "@test.com";
        signupFrom(floodingIp, blocked, unique("가입차단"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error.code").value("AUTH010"));

        assertThat(userRepository.existsByEmail(blocked)).isFalse();
        assertThat(mailSender.sentTo(blocked)).isEmpty();

        signupFrom("203.0.113.20", unique("signup-other-ip") + "@test.com", unique("다른IP"))
                .andExpect(status().isCreated());
    }

    private ResultActions signupFrom(String ip, String email, String nickname) throws Exception {
        return mockMvc.perform(post("/api/auth/signup")
                .with(request -> {
                    request.setRemoteAddr(ip);
                    return request;
                })
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"email":"%s","password":"password123!","nickname":"%s"}
                        """.formatted(email, nickname)));
    }

    @Test
    @DisplayName("없는 재설정 토큰은 AUTH009로 거부된다 (AUTH-7-TC003)")
    void unknownResetTokenIsRejected() throws Exception {
        reset("this-token-never-existed", "new-password-1234!")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("AUTH009"));
    }

    @Test
    @DisplayName("새 비밀번호가 8자 미만이면 걸러지고, 그때 토큰은 아직 살아 있다 (AUTH-7-TC005)")
    void resetRejectsWeakPasswordWithoutBurningToken() throws Exception {
        String email = unique("weak") + "@test.com";
        signup(email, unique("약한"));
        mailSender.clear();

        resetRequest(email).andExpect(status().isOk());
        String token = mailSender.tokenFromLastMailTo(email);

        for (String weak : new String[]{"short", "12345678", "abcd1234"}) {
            reset(token, weak)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("C001"));
        }

        reset(token, "new-password-1234!").andExpect(status().isOk());
    }

    @Test
    @DisplayName("재설정하는 새 비밀번호도 72바이트까지만 받고, 넘어서 거절된 링크는 아직 살아 있다 (AUTH-7, AUTH-M32)")
    void resetRejectsPasswordOver72Bytes() throws Exception {
        String exactly72Bytes = "가".repeat(23) + "a1!";
        String email = unique("reset-bytes") + "@test.com";
        signup(email, unique("긴비번"));
        mailSender.clear();
        resetRequest(email).andExpect(status().isOk());
        String token = mailSender.tokenFromLastMailTo(email);

        reset(token, exactly72Bytes + "b")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("C001"))
                .andExpect(jsonPath("$.error.fieldErrors[0].message")
                        .value("비밀번호가 너무 깁니다. 한글은 한 글자가 3바이트로 계산됩니다."));

        reset(token, exactly72Bytes).andExpect(status().isOk());
        login(email, exactly72Bytes).andExpect(status().isOk());
    }
}
