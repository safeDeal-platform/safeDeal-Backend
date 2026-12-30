package com.safedeal.domain.auth;

import com.safedeal.domain.auth.client.KakaoOauthProperties;
import com.safedeal.domain.auth.entity.OauthAccount;
import com.safedeal.domain.auth.entity.OauthProvider;
import com.safedeal.domain.auth.exception.AuthErrorCode;
import com.safedeal.domain.auth.repository.OauthAccountRepository;
import com.safedeal.domain.auth.repository.OauthTicketStore;
import com.safedeal.domain.auth.repository.OauthTicketStore.SignupTicket;
import com.safedeal.domain.auth.service.AuthCommandService;
import com.safedeal.domain.auth.service.OauthCommandService;
import com.safedeal.domain.user.entity.User;
import com.safedeal.domain.user.entity.UserRole;
import com.safedeal.domain.user.repository.UserRepository;
import com.safedeal.global.exception.BusinessException;
import com.safedeal.global.exception.CommonErrorCode;
import com.safedeal.global.exception.ErrorCode;
import com.safedeal.global.util.SecureToken;
import com.safedeal.testsupport.FakeKakaoOauthClient;
import com.safedeal.testsupport.IntegrationTestSupport;
import jakarta.servlet.http.Cookie;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.startsWith;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Transactional
@AutoConfigureMockMvc
class KakaoOauthContractTest extends IntegrationTestSupport {

    private static final String KAKAO_ID = "990000000001";
    private static final String EMAIL = "kakao-contract@safedeal.test";

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    TransactionTemplate transactionTemplate;

    @Autowired
    FakeKakaoOauthClient kakao;

    @Autowired
    KakaoOauthProperties kakaoProperties;

    @Autowired
    OauthCommandService oauthCommandService;

    @Autowired
    AuthCommandService authCommandService;

    @Autowired
    OauthTicketStore ticketStore;

    @Autowired
    OauthAccountRepository oauthAccountRepository;

    @Autowired
    UserRepository userRepository;

    @BeforeEach
    void resetKakao() {
        kakao.reset();
    }

    @Test
    @DisplayName("연결 기록에는 회원·공급자 이름·카카오 회원번호·연결 시각만 남고 카카오 토큰과 이메일은 없다 (AUTH-5)")
    void linkStoresOnlyIdentifiers() {
        Long id = oauthAccountRepository.saveAndFlush(OauthAccount.link(42L, OauthProvider.KAKAO, KAKAO_ID)).getId();

        Map<String, Object> row = jdbcTemplate.queryForMap("SELECT * FROM oauth_accounts WHERE id = ?", id);

        assertThat(row).containsOnlyKeys("id", "user_id", "provider", "provider_user_id", "created_at")
                .containsEntry("user_id", 42L)
                .containsEntry("provider", "KAKAO")
                .containsEntry("provider_user_id", KAKAO_ID);
    }

    @Test
    @DisplayName("카카오 계정 하나는 회원 한 명에게만 붙는다 — 앱 검사를 지나쳐도 DB가 막는다 (AUTH-5)")
    void oneKakaoAccountBelongsToOneUser() {
        oauthAccountRepository.saveAndFlush(OauthAccount.link(42L, OauthProvider.KAKAO, KAKAO_ID));

        assertThatThrownBy(() -> oauthAccountRepository.saveAndFlush(
                OauthAccount.link(43L, OauthProvider.KAKAO, KAKAO_ID)))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uk_oauth_accounts_provider_user");
    }

    @Test
    @DisplayName("회원 한 명에게 카카오 계정이 두 개 붙지 않는다 — 앱 검사를 지나쳐도 DB가 막는다 (AUTH-5)")
    void oneUserHasOneKakaoAccount() {
        oauthAccountRepository.saveAndFlush(OauthAccount.link(42L, OauthProvider.KAKAO, KAKAO_ID));

        assertThatThrownBy(() -> oauthAccountRepository.saveAndFlush(
                OauthAccount.link(42L, OauthProvider.KAKAO, "990000000002")))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uk_oauth_accounts_user_provider");
    }

    @Test
    @DisplayName("이미 연결된 회원은 나중에 이메일 동의를 거둬도 같은 회원으로 로그인된다 (AUTH-5)")
    void linkedMemberLogsInWithoutEmail() {
        User linked = userRepository.saveAndFlush(User.createOauth(EMAIL, "동의철회"));
        oauthAccountRepository.saveAndFlush(OauthAccount.link(linked.getId(), OauthProvider.KAKAO, KAKAO_ID));
        kakao.register("code", FakeKakaoOauthClient.account(Long.parseLong(KAKAO_ID), true, null, null, null));
        String state = oauthCommandService.start().state();

        assertThat(oauthCommandService.callback("code", state, state, null).tokens().user().getId())
                .isEqualTo(linked.getId());
    }

    @Test
    @DisplayName("카카오가 대문자로 준 이메일도 소문자로 바꿔 가입 티켓에 담는다 (AUTH-5)")
    void signupTicketHoldsNormalizedEmail() {
        kakao.register("code", FakeKakaoOauthClient.verified(Long.parseLong(KAKAO_ID), "KAKAO-Contract@SafeDeal.test"));
        String state = oauthCommandService.start().state();

        String ticket = oauthCommandService.callback("code", state, state, null).signupTicket();

        assertThat(ticketStore.findSignupTicket(ticket)).contains(new SignupTicket(KAKAO_ID, EMAIL));
    }

    @Test
    @DisplayName("자동 연결 직전에 다른 요청이 먼저 연결하면 C009다 (AUTH-5, AUTH-M23)")
    void lostAutoLinkRaceIsConflict() {
        User local = User.createLocal(EMAIL, "hash", "연결경쟁");
        local.verifyEmail();
        userRepository.saveAndFlush(local);
        oauthAccountRepository.saveAndFlush(OauthAccount.link(local.getId(), OauthProvider.KAKAO, "990000000002"));
        OauthAccountRepository checkedTooEarly = mock(OauthAccountRepository.class, delegatesTo(oauthAccountRepository));
        doReturn(false).when(checkedTooEarly).existsByUserIdAndProvider(local.getId(), OauthProvider.KAKAO);
        OauthCommandService racing = service(ticketStore, checkedTooEarly);
        kakao.register("code", FakeKakaoOauthClient.verified(Long.parseLong(KAKAO_ID), EMAIL));
        String state = racing.start().state();

        assertRejected(() -> racing.callback("code", state, state, null), CommonErrorCode.CONCURRENT_MODIFICATION);
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @DisplayName("같은 가입 티켓을 다른 요청이 먼저 쓰면 AUTH016이고 방금 만든 계정도 되돌린다 (AUTH-5, AUTH-M24)")
    void lostTicketRaceRollsBackAccount() {
        String ticket = SecureToken.generate();
        ticketStore.saveSignupTicket(ticket, KAKAO_ID, EMAIL);
        OauthTicketStore usedByOther = mock(OauthTicketStore.class, delegatesTo(ticketStore));
        doReturn(false).when(usedByOther).consumeSignupTicket(ticket);
        OauthCommandService racing = service(usedByOther, oauthAccountRepository);

        assertRejected(() -> transactionTemplate.execute(status -> racing.completeSignup(ticket, "티켓경쟁")),
                AuthErrorCode.INVALID_OAUTH_SIGNUP_TICKET);

        assertThat(userRepository.existsByEmail(EMAIL)).isFalse();
    }

    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    @DisplayName("카카오를 기다리는 동안에는 DB 트랜잭션을 열어 두지 않는다 (AUTH-5)")
    void kakaoIsCalledOutsideTransaction() {
        kakao.register("code", FakeKakaoOauthClient.verified(Long.parseLong(KAKAO_ID), EMAIL));
        String state = oauthCommandService.start().state();

        assertThat(oauthCommandService.callback("code", state, state, null).signupTicket()).isNotBlank();

        assertThat(kakao.fetchCount()).isOne();
        assertThat(kakao.calledInTransaction()).isFalse();
    }

    @Test
    @DisplayName("가입 티켓에 넣은 이메일은 구분자(|)가 들어 있어도 그대로 돌아온다 (AUTH-5, AUTH-M25)")
    void signupTicketKeepsEmailWithDelimiter() {
        String ticket = SecureToken.generate();

        ticketStore.saveSignupTicket(ticket, KAKAO_ID, "min|su@safedeal.test");

        assertThat(ticketStore.findSignupTicket(ticket)).contains(new SignupTicket(KAKAO_ID, "min|su@safedeal.test"));
    }

    @Test
    @DisplayName("가입 본문에 이메일·역할·점수를 실어도 무시하고, 티켓의 이메일과 기본값으로 만들어 응답한다 (AUTH-5, AUTH-M26)")
    void signupIgnoresExtraFields() throws Exception {
        String ticket = SecureToken.generate();
        ticketStore.saveSignupTicket(ticket, KAKAO_ID, EMAIL);

        ResultActions response = mockMvc.perform(post("/api/auth/oauth/kakao/signup")
                        .cookie(new Cookie("oauthSignup", ticket))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"nickname":"덧붙인값","email":"evil@safedeal.test","role":"ADMIN","trustScore":1000}
                                """))
                .andExpect(status().isCreated());

        User created = userRepository.findByEmailAndDeletedAtIsNull(EMAIL).orElseThrow();
        assertThat(created.getNickname()).isEqualTo("덧붙인값");
        assertThat(created.getRole()).isEqualTo(UserRole.USER);
        assertThat(created.getTrustScore()).isEqualTo(500);
        assertThat(userRepository.existsByEmail("evil@safedeal.test")).isFalse();
        response.andExpect(jsonPath("$.data.publicId").value(created.getPublicId()))
                .andExpect(jsonPath("$.data.role").value("USER"))
                .andExpect(jsonPath("$.data.trustScore").value(50.0));
    }

    @Test
    @DisplayName("콜백에 다른 주소를 실어 보내도 설정해 둔 프런트 주소로만 돌려보낸다 (AUTH-5)")
    void redirectTargetNeverComesFromRequest() throws Exception {
        mockMvc.perform(get("/api/auth/oauth/kakao/callback")
                        .queryParam("state", "made-up")
                        .queryParam("redirect_uri", "https://evil.example.com")
                        .cookie(new Cookie("oauthState", "made-up")))
                .andExpect(status().isFound())
                .andExpect(header().string(HttpHeaders.LOCATION, startsWith(kakaoProperties.getFrontendCallbackUrl() + "?")));
    }

    private OauthCommandService service(OauthTicketStore tickets, OauthAccountRepository accounts) {
        return new OauthCommandService(transactionTemplate, kakao, tickets, accounts, userRepository, authCommandService);
    }

    private static void assertRejected(ThrowingCallable call, ErrorCode expected) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(expected));
    }
}
