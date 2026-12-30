package com.safedeal.domain.auth;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import java.util.Locale;
import java.util.Set;

import static org.hamcrest.Matchers.greaterThan;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles({"local", "test"})
@Testcontainers
class AuthFlowTest {

    private static final String PROTECTED_PROBE = "/__test/me";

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
    StringRedisTemplate redisTemplate;

    private static int sequence = 0;

    private static String unique(String prefix) {
        return prefix + (++sequence);
    }

    @BeforeEach
    void resetRateLimits() {
        Set<String> keys = redisTemplate.keys("auth:mail-rate:v1:*");
        if (keys != null && !keys.isEmpty()) {
            redisTemplate.delete(keys);
        }
    }

    @Test
    @DisplayName("가입·로그인 응답은 같은 모양이고 프로필·신뢰도까지 함께 준다 (AUTH-1-TC001)")
    void authResponseCarriesProfile() throws Exception {
        String email = unique("profile") + "@test.com";
        String nickname = unique("프로필");

        mockMvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(signupBody(email, nickname)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.publicId").isNotEmpty())
                .andExpect(jsonPath("$.data.nickname").value(nickname))
                .andExpect(jsonPath("$.data.role").value("USER"))
                .andExpect(jsonPath("$.data.emailVerified").value(false))
                .andExpect(jsonPath("$.data.trustScore").value(50.0))
                .andExpect(jsonPath("$.data.expiresIn").value(greaterThan(0)));

        mockMvc.perform(loginRequest(email, "password123!"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nickname").value(nickname))
                .andExpect(jsonPath("$.data.role").value("USER"))
                .andExpect(jsonPath("$.data.emailVerified").value(false))
                .andExpect(jsonPath("$.data.trustScore").value(50.0));
    }

    @Test
    @DisplayName("재발급 응답에는 유저 정보가 실리지 않는다 (AUTH-3-TC001)")
    void reissueReturnsTokenOnly() throws Exception {
        MvcResult signedUp = signup(unique("reissue-shape") + "@test.com", unique("재발급모양"));
        MockCookie refresh = (MockCookie) signedUp.getResponse().getCookie("refreshToken");

        mockMvc.perform(post("/api/auth/reissue").cookie(refresh))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.data.expiresIn").value(greaterThan(0)))
                .andExpect(jsonPath("$.data.nickname").doesNotExist())
                .andExpect(jsonPath("$.data.trustScore").doesNotExist());
    }

    @Test
    @DisplayName("영문·숫자·특수문자 중 하나라도 빠진 비밀번호는 가입이 거절된다 (AUTH-1)")
    void signupRejectsPasswordMissingACharacterType() throws Exception {
        for (String weak : new String[]{"12345678", "abcdefgh", "abcd1234", "abcd!@#$", "1234!@#$", "한글한글한글1a", "abc12345 "}) {
            signupWithPassword(unique("weakpw") + "@test.com", weak)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("C001"))
                    .andExpect(jsonPath("$.error.fieldErrors.length()").value(1))
                    .andExpect(jsonPath("$.error.fieldErrors[0].field").value("password"))
                    .andExpect(jsonPath("$.error.fieldErrors[0].message")
                            .value("비밀번호는 영문, 숫자, 특수문자를 모두 포함해야 합니다."));
        }
    }

    @Test
    @DisplayName("줄바꿈이 섞여 있어도 영문·숫자·특수문자를 모두 갖춘 비밀번호는 가입된다 (AUTH-1)")
    void signupAcceptsPasswordWithLineTerminator() throws Exception {
        for (String password : new String[]{"abc\\n!1234", "abc!1234\\u2028"}) {
            String email = unique("lfpw") + "@test.com";
            signupWithPassword(email, password).andExpect(status().isCreated());

            mockMvc.perform(loginRequest(email, password)).andExpect(status().isOk());
        }
    }

    @Test
    @DisplayName("비밀번호는 8자 이상 64자 이하만 받는다 (AUTH-1, AUTH-M01)")
    void signupPasswordLengthIsBetween8And64() throws Exception {
        for (String wrongLength : new String[]{"abcde1!", "a1!" + "x".repeat(62)}) {
            signupWithPassword(unique("pwlen") + "@test.com", wrongLength)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("C001"))
                    .andExpect(jsonPath("$.error.fieldErrors.length()").value(1))
                    .andExpect(jsonPath("$.error.fieldErrors[0].field").value("password"));
        }

        for (String allowed : new String[]{"abcdef1!", "a1!" + "x".repeat(61)}) {
            signupWithPassword(unique("pwlen") + "@test.com", allowed).andExpect(status().isCreated());
        }
    }

    @Test
    @DisplayName("비밀번호는 BCrypt가 다룰 수 있는 72바이트까지만 받고, 넘으면 입력 오류로 알린다 (AUTH-1, AUTH-M01)")
    void signupRejectsPasswordOver72Bytes() throws Exception {
        String exactly72Bytes = "가".repeat(23) + "a1!";

        signupWithPassword(unique("pwbytes") + "@test.com", exactly72Bytes + "b")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("C001"))
                .andExpect(jsonPath("$.error.fieldErrors.length()").value(1))
                .andExpect(jsonPath("$.error.fieldErrors[0].message")
                        .value("비밀번호가 너무 깁니다. 한글은 한 글자가 3바이트로 계산됩니다."));

        signupWithPassword(unique("pwbytes") + "@test.com", exactly72Bytes).andExpect(status().isCreated());
    }

    private ResultActions signupWithPassword(String email, String password) throws Exception {
        return mockMvc.perform(post("/api/auth/signup")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"email":"%s","password":"%s","nickname":"%s"}
                        """.formatted(email, password, unique("비번규칙"))));
    }

    private String signupBody(String email, String nickname) {
        return """
                {"email":"%s","password":"password123!","nickname":"%s"}
                """.formatted(email, nickname);
    }

    private MockHttpServletRequestBuilder loginRequest(String email, String password) {
        return post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"email":"%s","password":"%s"}
                        """.formatted(email, password));
    }

    private MvcResult signup(String email, String nickname) throws Exception {
        return mockMvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(signupBody(email, nickname)))
                .andExpect(status().isCreated())
                .andReturn();
    }

    private String accessTokenOf(MvcResult result) throws Exception {
        JsonNode body = objectMapper.readTree(result.getResponse().getContentAsString());
        return body.path("data").path("accessToken").asText();
    }

    @Test
    @DisplayName("가입하면 곧바로 로그인 상태가 되고, access는 바디로 refresh는 httpOnly 쿠키로 나간다 (AUTH-1-TC002)")
    void signupIssuesTokens() throws Exception {
        MvcResult result = signup(unique("signup") + "@test.com", unique("가입자"));

        assertThat(accessTokenOf(result)).isNotBlank();

        MockCookie refresh = (MockCookie) result.getResponse().getCookie("refreshToken");
        assertThat(refresh).isNotNull();
        assertThat(refresh.isHttpOnly()).isTrue();
        assertThat(refresh.getSecure()).isTrue();
        assertThat(refresh.getSameSite()).isEqualTo("Lax");
        assertThat(refresh.getPath()).isEqualTo("/api/auth");
        assertThat(result.getResponse().getContentAsString()).doesNotContain(refresh.getValue());
    }

    @Test
    @DisplayName("발급받은 access로 보호된 경로에 접근할 수 있고, principal이 채워진다 (AUTH-COM-TC001)")
    void accessTokenAuthenticatesProtectedApi() throws Exception {
        MvcResult signedUp = signup(unique("protected") + "@test.com", unique("보호"));
        String token = accessTokenOf(signedUp);

        mockMvc.perform(get(PROTECTED_PROBE).header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("USER"));

        mockMvc.perform(get(PROTECTED_PROBE))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("가입한 계정으로 로그인하면 새 토큰이 나온다 (AUTH-2-TC001)")
    void loginIssuesTokens() throws Exception {
        String email = unique("login") + "@test.com";
        signup(email, unique("로그인"));

        MvcResult result = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"password123!"}
                                """.formatted(email)))
                .andExpect(status().isOk())
                .andReturn();

        mockMvc.perform(get(PROTECTED_PROBE).header(HttpHeaders.AUTHORIZATION, "Bearer " + accessTokenOf(result)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("USER"));
        mockMvc.perform(post("/api/auth/reissue").cookie(result.getResponse().getCookie("refreshToken")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.accessToken").isNotEmpty());
    }

    @Test
    @DisplayName("중복 이메일은 AUTH001, 중복 닉네임은 AUTH002 (AUTH-1-TC004)")
    void duplicateSignupIsRejected() throws Exception {
        String email = unique("dup") + "@test.com";
        String nickname = unique("중복");
        signup(email, nickname);

        mockMvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(signupBody(email, unique("다른닉"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("AUTH001"));

        mockMvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(signupBody(unique("other") + "@test.com", nickname)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("AUTH002"));
    }

    @Test
    @DisplayName("대소문자만 다른 이메일로 가입을 시도해도 중복으로 막힌다 (AUTH-1-TC005)")
    void duplicateSignupIgnoresEmailCase() throws Exception {
        String email = unique("dup-case") + "@test.com";
        signup(email, unique("중복대소문자"));

        mockMvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(signupBody(email.toUpperCase(Locale.ROOT), unique("다른닉2"))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("AUTH001"));
    }

    @Test
    @DisplayName("이메일 앞뒤 공백은 trim되어 로그인된다 (AUTH-2-TC002)")
    void loginTrimsSurroundingWhitespace() throws Exception {
        String email = unique("trim") + "@test.com";
        signup(email, unique("공백"));

        mockMvc.perform(loginRequest(" " + email + " ", "password123!"))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("없는 계정과 틀린 비밀번호는 완전히 같은 401을 준다 (계정 열거 방지) (AUTH-2-TC003)")
    void loginFailuresAreIndistinguishable() throws Exception {
        String email = unique("enum") + "@test.com";
        signup(email, unique("열거"));

        String wrongPassword = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","password":"totally-wrong-password"}
                                """.formatted(email)))
                .andExpect(status().isUnauthorized())
                .andReturn().getResponse().getContentAsString();

        String unknownAccount = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"no-such-account@test.com","password":"totally-wrong-password"}
                                """))
                .andExpect(status().isUnauthorized())
                .andReturn().getResponse().getContentAsString();

        JsonNode a = objectMapper.readTree(wrongPassword).path("error");
        JsonNode b = objectMapper.readTree(unknownAccount).path("error");
        assertThat(a.path("code").asText()).isEqualTo(b.path("code").asText()).isEqualTo("AUTH003");
        assertThat(a.path("message").asText()).isEqualTo(b.path("message").asText());
    }

    @Test
    @DisplayName("재발급하면 새 토큰이 나오고, 직전 refresh를 다시 쓰면 재사용으로 보고 전 세션을 끊는다 (AUTH-3-TC003)")
    void reissueRotatesAndDetectsReuse() throws Exception {
        MvcResult signedUp = signup(unique("rtr") + "@test.com", unique("회전"));
        MockCookie first = (MockCookie) signedUp.getResponse().getCookie("refreshToken");
        assertThat(first).isNotNull();

        MvcResult reissued = mockMvc.perform(post("/api/auth/reissue").cookie(first))
                .andExpect(status().isOk())
                .andReturn();
        MockCookie second = (MockCookie) reissued.getResponse().getCookie("refreshToken");
        assertThat(second).isNotNull();
        assertThat(second.getValue()).isNotEqualTo(first.getValue());

        mockMvc.perform(post("/api/auth/reissue").cookie(first))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("AUTH004"));

        mockMvc.perform(post("/api/auth/reissue").cookie(second))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("refresh 쿠키 없이 재발급하면 AUTH007 (AUTH-3-TC002)")
    void reissueWithoutCookie() throws Exception {
        mockMvc.perform(post("/api/auth/reissue"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("AUTH007"));
    }

    @Test
    @DisplayName("로그아웃하면 access가 블랙리스트에 올라가고 쿠키가 삭제된다 (AUTH-4-TC003)")
    void logoutBlacklistsAccessAndClearsCookie() throws Exception {
        MvcResult signedUp = signup(unique("logout") + "@test.com", unique("로그아웃"));
        String token = accessTokenOf(signedUp);
        MockCookie refresh = (MockCookie) signedUp.getResponse().getCookie("refreshToken");

        MvcResult loggedOut = mockMvc.perform(post("/api/auth/logout")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .cookie(refresh))
                .andExpect(status().isOk())
                .andReturn();

        MockCookie cleared = (MockCookie) loggedOut.getResponse().getCookie("refreshToken");
        assertThat(cleared).isNotNull();
        assertThat(cleared.getMaxAge()).isZero();

        mockMvc.perform(get(PROTECTED_PROBE).header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/auth/reissue").cookie(refresh))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("로그아웃은 토큰이 하나도 없어도 200 (만료 후에도 쿠키는 지워져야 한다) (AUTH-4-TC001)")
    void logoutWithoutTokensStillSucceeds() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/auth/logout"))
                .andExpect(status().isOk())
                .andReturn();
        MockCookie cleared = (MockCookie) result.getResponse().getCookie("refreshToken");
        assertThat(cleared).isNotNull();
        assertThat(cleared.getMaxAge()).isZero();
    }

    @Test
    @DisplayName("위조 토큰으로는 인증되지 않는다 (AUTH-COM-TC003)")
    void forgedTokenIsRejected() throws Exception {
        mockMvc.perform(get(PROTECTED_PROBE)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer forged.token.value"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("refresh 토큰을 Authorization 헤더에 넣어도 인증되지 않는다 (typ 구분) (AUTH-COM-TC004)")
    void refreshTokenCannotBeUsedAsAccess() throws Exception {
        MvcResult signedUp = signup(unique("typ") + "@test.com", unique("타입"));
        MockCookie refresh = (MockCookie) signedUp.getResponse().getCookie("refreshToken");
        assertThat(refresh).isNotNull();

        mockMvc.perform(get(PROTECTED_PROBE)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + refresh.getValue()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("공개 경로는 토큰 없이도 열려 있다 (인증 필터가 공개 API를 막지 않는다) (AUTH-COM-TC002)")
    void publicEndpointsRemainOpen() throws Exception {
        mockMvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }

    @Test
    @DisplayName("비밀번호를 5회 틀리면 잠기고, 잠긴 동안에는 올바른 비밀번호도 통과하지 않는다 (AUTH-8) (AUTH-8-TC002)")
    void bruteForceLocksAccount() throws Exception {
        String email = unique("brute") + "@test.com";
        signup(email, unique("무차별"));

        for (int attempt = 1; attempt <= 5; attempt++) {
            mockMvc.perform(loginRequest(email, "wrong-password"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error.code").value("AUTH003"));
        }

        mockMvc.perform(loginRequest(email, "wrong-password"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error.code").value("AUTH006"));

        mockMvc.perform(loginRequest(email, "password123!"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error.code").value("AUTH006"));
    }

    @Test
    @DisplayName("로그인에 성공하면 실패 카운터가 초기화된다 (AUTH-8-TC001)")
    void successfulLoginClearsFailureCounter() throws Exception {
        String email = unique("counter") + "@test.com";
        signup(email, unique("카운터"));

        for (int attempt = 1; attempt <= 4; attempt++) {
            mockMvc.perform(loginRequest(email, "wrong-password"))
                    .andExpect(status().isUnauthorized());
        }
        mockMvc.perform(loginRequest(email, "password123!")).andExpect(status().isOk());

        for (int attempt = 1; attempt <= 4; attempt++) {
            mockMvc.perform(loginRequest(email, "wrong-password"))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error.code").value("AUTH003"));
        }
    }

    @Test
    @DisplayName("잠금은 계정 단위라 다른 계정의 로그인을 막지 않는다 (AUTH-8-TC003)")
    void lockIsScopedToAccount() throws Exception {
        String locked = unique("victim") + "@test.com";
        String other = unique("bystander") + "@test.com";
        signup(locked, unique("피해자"));
        signup(other, unique("이웃"));

        for (int attempt = 1; attempt <= 5; attempt++) {
            mockMvc.perform(loginRequest(locked, "wrong-password"))
                    .andExpect(status().isUnauthorized());
        }
        mockMvc.perform(loginRequest(locked, "password123!"))
                .andExpect(status().isTooManyRequests());

        mockMvc.perform(loginRequest(other, "password123!"))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("로그인 실패 잠금은 이메일 대소문자와 무관하게 같은 계정으로 집계된다 (AUTH-8-TC004)")
    void loginLockIgnoresEmailCase() throws Exception {
        String email = unique("brute-case") + "@test.com";
        signup(email, unique("무차별대소문자"));
        String upper = email.toUpperCase(Locale.ROOT);

        for (int attempt = 1; attempt <= 5; attempt++) {
            mockMvc.perform(loginRequest(attempt % 2 == 0 ? upper : email, "wrong-password"))
                    .andExpect(status().isUnauthorized());
        }
        mockMvc.perform(loginRequest(upper, "password123!"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error.code").value("AUTH006"));
    }
}
