package com.safedeal.domain.auth.repository;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.mockito.Mockito.mock;

class OauthTicketStoreTest {

    private static final OauthTicketStore STORE = new OauthTicketStore(mock(StringRedisTemplate.class, invocation -> {
        throw new RedisConnectionFailureException("redis down");
    }));

    static Stream<Arguments> everyAccess() {
        return Stream.of(
                arguments("state 저장", (ThrowingCallable) () -> STORE.saveState("state")),
                arguments("state 확인", (ThrowingCallable) () -> STORE.consumeState("state")),
                arguments("가입 티켓 저장", (ThrowingCallable) () -> STORE.saveSignupTicket("ticket", "1", "minsu@test.com")),
                arguments("가입 티켓 조회", (ThrowingCallable) () -> STORE.findSignupTicket("ticket")),
                arguments("가입 티켓 소진", (ThrowingCallable) () -> STORE.consumeSignupTicket("ticket")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("everyAccess")
    @DisplayName("Redis가 죽으면 확인을 건너뛰어 통과시키지 않고 실패시킨다 (AUTH-5)")
    void neverPassesWhenRedisIsDown(String name, ThrowingCallable access) {
        assertThatThrownBy(access).isInstanceOf(RedisConnectionFailureException.class);
    }
}
