package com.safedeal.domain.auth;

import com.jayway.jsonpath.JsonPath;
import com.safedeal.domain.user.entity.User;
import com.safedeal.domain.user.repository.UserRepository;
import com.safedeal.global.security.JwtTokenProvider;
import com.safedeal.testsupport.IntegrationTestSupport;
import com.safedeal.testsupport.RecordingMailSender;
import jakarta.persistence.EntityManager;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.redis.connection.DataType;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Transactional
@AutoConfigureMockMvc
class LoginSessionContractTest extends IntegrationTestSupport {

    private static final String PASSWORD = "minsu-pass-1!";
    private static final Instant LONG_AGO = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant FAR_FUTURE = Instant.parse("2100-01-01T00:00:00Z");

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    StringRedisTemplate redisTemplate;

    @Autowired
    EntityManager entityManager;

    @Autowired
    UserRepository userRepository;

    @Autowired
    PasswordEncoder passwordEncoder;

    @Autowired
    RecordingMailSender mailSender;

    @ParameterizedTest
    @CsvSource({"이메일아님, minsu-pass-1!", "minsu@safedeal.test, 1"})
    @DisplayName("이메일 형식이나 비밀번호 길이가 틀려도 형식 오류가 아니라 없는 계정과 같은 401(AUTH003)이다 (AUTH-2)")
    void malformedCredentialsLookLikeWrongOnes(String email, String password) throws Exception {
        login(email, password)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("AUTH003"));
    }

    @ParameterizedTest
    @CsvSource({"'', minsu-pass-1!", "minsu@safedeal.test, ''"})
    @DisplayName("이메일이나 비밀번호를 비우고 로그인하면 400(C001)이다 (AUTH-2, AUTH-M09)")
    void blankCredentialsAreRejected(String email, String password) throws Exception {
        login(email, password)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("C001"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"SUSPENDED", "BANNED"})
    @DisplayName("제재 사실은 비밀번호를 맞힌 본인에게만 알린다 (AUTH-2, AUTH-M04·M05)")
    void sanctionIsRevealedOnlyToOwner(String sanctioned) throws Exception {
        User user = member("sanction-" + sanctioned.toLowerCase() + "@safedeal.test");
        change("UPDATE users SET status = '" + sanctioned + "' WHERE id = ?", user);

        login(user.getEmail(), "wrong-pass-1!")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("AUTH003"));
        login(user.getEmail(), PASSWORD)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error.code").value("AUTH005"));
    }

    @Test
    @DisplayName("탈퇴한 회원의 이메일로 다시 가입하면 서버 오류가 아니라 409(AUTH001)다 (AUTH-1, AUTH-M02)")
    void withdrawnEmailIsStillTaken() throws Exception {
        User user = member("withdrawn@safedeal.test");
        change("UPDATE users SET deleted_at = NOW() WHERE id = ?", user);

        signup(user.getEmail(), "다시가입", "198.51.100.1")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("AUTH001"));
    }

    @Test
    @DisplayName("로그인·재발급 본문에는 정해진 필드만 있고 refresh는 없다 (AUTH-2·AUTH-3)")
    void bodyNeverCarriesRefresh() throws Exception {
        User user = member("body@safedeal.test");

        MvcResult login = login(user.getEmail(), PASSWORD)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.keys()").value(containsInAnyOrder("publicId", "nickname", "role",
                        "emailVerified", "trustScore", "accessToken", "expiresIn")))
                .andReturn();
        MvcResult reissue = reissue(refreshOf(login))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.keys()").value(containsInAnyOrder("accessToken", "expiresIn")))
                .andReturn();

        assertThat(login.getResponse().getContentAsString()).doesNotContain(refreshOf(login));
        assertThat(reissue.getResponse().getContentAsString()).doesNotContain(refreshOf(reissue));
    }

    @Test
    @DisplayName("로그인과 재발급 모두 access는 30분, refresh와 그 쿠키는 3일이고 expiresIn은 access의 남은 초다 (AUTH-2·AUTH-3, AUTH-M06·M07)")
    void issuedTokensLiveAsLongAsPolicySays() throws Exception {
        MvcResult login = login(member("lifetime@safedeal.test").getEmail(), PASSWORD).andReturn();
        MvcResult reissue = reissue(refreshOf(login)).andReturn();

        for (MvcResult issued : new MvcResult[]{login, reissue}) {
            assertThat(lifetimeSeconds(accessOf(issued))).isEqualTo(1_800);
            assertThat(lifetimeSeconds(refreshOf(issued))).isEqualTo(259_200);
            assertThat(issued.getResponse().getCookie("refreshToken").getMaxAge()).isBetween(259_100, 259_200);
            assertThat(JsonPath.<Integer>read(issued.getResponse().getContentAsString(), "$.data.expiresIn"))
                    .isBetween(1_700, 1_800);
        }
    }

    @Test
    @DisplayName("기기마다 refresh를 따로 기억해 두 기기 모두 재발급되고, 원문 대신 해시와 만료 시각만 저장한다 (AUTH-3, AUTH-M12·M13)")
    void whitelistKeepsHashPerDevice() throws Exception {
        User user = member("devices@safedeal.test");
        String phone = refreshOf(login(user.getEmail(), PASSWORD).andReturn());
        String laptop = refreshOf(login(user.getEmail(), PASSWORD).andReturn());

        assertThat(redisTemplate.type(whitelistOf(user))).isEqualTo(DataType.HASH);
        Map<Object, Object> devices = redisTemplate.opsForHash().entries(whitelistOf(user));
        assertThat(devices).containsOnlyKeys(claim(phone, "jti"), claim(laptop, "jti"));
        for (String refresh : new String[]{phone, laptop}) {
            String[] stored = devices.get(claim(refresh, "jti")).toString().split("\\|");
            assertThat(stored[0]).isEqualTo(JwtTokenProvider.hash(refresh));
            assertThat(Instant.ofEpochMilli(Long.parseLong(stored[1])).getEpochSecond())
                    .isEqualTo(((Number) claim(refresh, "exp")).longValue());
        }
        assertThat(redisTemplate.getExpire(whitelistOf(user), TimeUnit.SECONDS))
                .isBetween(Duration.ofDays(4).toSeconds() - 60, Duration.ofDays(4).toSeconds());

        reissue(phone).andExpect(status().isOk());
        reissue(laptop).andExpect(status().isOk());
    }

    @Test
    @DisplayName("저장된 만료 시각이 지났거나 해시가 다른 refresh는 그 기기만 끊는다 (AUTH-3, AUTH-M11)")
    void staleEntryCutsOnlyThatDevice() throws Exception {
        User user = member("stale@safedeal.test");
        String expired = refreshOf(login(user.getEmail(), PASSWORD).andReturn());
        String replaced = refreshOf(login(user.getEmail(), PASSWORD).andReturn());
        String healthy = refreshOf(login(user.getEmail(), PASSWORD).andReturn());
        overwrite(user, expired, JwtTokenProvider.hash(expired) + "|" + LONG_AGO.toEpochMilli());
        overwrite(user, replaced, JwtTokenProvider.hash("other") + "|" + FAR_FUTURE.toEpochMilli());

        for (String refresh : new String[]{expired, replaced}) {
            reissue(refresh)
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error.code").value("AUTH004"));
        }

        assertThat(redisTemplate.opsForHash().keys(whitelistOf(user))).containsExactly(claim(healthy, "jti"));
        reissue(healthy).andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "UPDATE users SET status = 'SUSPENDED' WHERE id = ?",
            "UPDATE users SET status = 'BANNED' WHERE id = ?",
            "UPDATE users SET deleted_at = NOW() WHERE id = ?"})
    @DisplayName("제재되거나 탈퇴한 회원은 남은 refresh로 재발급받지 못한다 (AUTH-3, AUTH-M10)")
    void inactiveMemberCannotReissue(String becomeInactive) throws Exception {
        User user = member("inactive@safedeal.test");
        String refresh = refreshOf(login(user.getEmail(), PASSWORD).andReturn());
        change(becomeInactive, user);

        reissue(refresh)
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("AUTH004"));
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @DisplayName("refresh를 기억하지 못하면 가입도 되돌리고 메일도 보내지 않는다 (AUTH-1, AUTH-M03)")
    void signupIsUndoneWhenRefreshCannotBeStored() throws Exception {
        String email = "undone@safedeal.test";
        String brokenWhitelist = breakWhitelistOfNextMember();
        try {
            signup(email, "되돌린가입", "198.51.100.2").andExpect(status().isInternalServerError());
        } finally {
            redisTemplate.delete(brokenWhitelist);
        }

        assertThat(userRepository.existsByEmail(email)).isFalse();
        assertThat(mailSender.sentTo(email)).isEmpty();
    }

    private String breakWhitelistOfNextMember() {
        User previous = member("previous@safedeal.test");
        userRepository.delete(previous);
        String key = "auth:refresh:v1:" + (previous.getId() + 1);
        redisTemplate.opsForValue().set(key, "not-a-hash");
        return key;
    }

    private User member(String email) {
        User user = userRepository.saveAndFlush(
                User.createLocal(email, passwordEncoder.encode(PASSWORD), "로그인계약회원"));
        redisTemplate.delete(whitelistOf(user));
        return user;
    }

    private void change(String sql, User user) {
        entityManager.flush();
        assertThat(jdbcTemplate.update(sql, user.getId())).isOne();
        entityManager.clear();
    }

    private void overwrite(User user, String refresh, String value) {
        redisTemplate.opsForHash().put(whitelistOf(user), claim(refresh, "jti"), value);
    }

    private ResultActions login(String email, String password) throws Exception {
        return mockMvc.perform(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"email":"%s","password":"%s"}
                        """.formatted(email, password)));
    }

    private ResultActions signup(String email, String nickname, String ip) throws Exception {
        return mockMvc.perform(post("/api/auth/signup")
                .with(request -> {
                    request.setRemoteAddr(ip);
                    return request;
                })
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"email":"%s","password":"%s","nickname":"%s"}
                        """.formatted(email, PASSWORD, nickname)));
    }

    private ResultActions reissue(String refresh) throws Exception {
        return mockMvc.perform(post("/api/auth/reissue").cookie(new Cookie("refreshToken", refresh)));
    }

    private static String whitelistOf(User user) {
        return "auth:refresh:v1:" + user.getId();
    }

    private static String accessOf(MvcResult result) throws Exception {
        return JsonPath.read(result.getResponse().getContentAsString(), "$.data.accessToken");
    }

    private static String refreshOf(MvcResult result) {
        return result.getResponse().getCookie("refreshToken").getValue();
    }

    private static int lifetimeSeconds(String token) {
        return (Integer) claim(token, "exp") - (Integer) claim(token, "iat");
    }

    private static Object claim(String token, String name) {
        String payload = new String(Base64.getUrlDecoder().decode(token.split("\\.")[1]), StandardCharsets.UTF_8);
        return JsonPath.read(payload, "$." + name);
    }
}
