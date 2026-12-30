package com.safedeal.domain.auth.client;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class KakaoProfileTest {

    private static KakaoProfile profile(Boolean needsAgreement, Boolean valid, Boolean verified, String email) {
        return new KakaoProfile(1L, new KakaoProfile.Account(needsAgreement, valid, verified, email));
    }

    @Test
    @DisplayName("동의함·유효·검증됨이 모두 참이면 이메일을 준다 (AUTH-5-TC031)")
    void allConditionsMet() {
        assertThat(profile(false, true, true, "a@kakao.com").verifiedEmail()).contains("a@kakao.com");
    }

    @Test
    @DisplayName("조건 하나라도 어긋나거나 값이 없으면 이메일을 주지 않는다 (AUTH-5-TC036)")
    void anyConditionFails() {
        assertThat(profile(true, true, true, "a@kakao.com").verifiedEmail()).as("동의하지 않음").isEmpty();
        assertThat(profile(false, false, true, "a@kakao.com").verifiedEmail()).as("무효 주소").isEmpty();
        assertThat(profile(false, true, false, "a@kakao.com").verifiedEmail()).as("카카오가 검증하지 않음").isEmpty();
        assertThat(profile(null, true, true, "a@kakao.com").verifiedEmail()).as("동의 여부 없음").isEmpty();
        assertThat(profile(false, null, true, "a@kakao.com").verifiedEmail()).as("유효 여부 없음").isEmpty();
        assertThat(profile(false, true, null, "a@kakao.com").verifiedEmail()).as("검증 여부 없음").isEmpty();
        assertThat(profile(false, true, true, null).verifiedEmail()).as("주소 없음").isEmpty();
        assertThat(profile(false, true, true, " ").verifiedEmail()).as("빈 주소").isEmpty();
        assertThat(new KakaoProfile(1L, null).verifiedEmail()).as("kakao_account 없음").isEmpty();
    }
}
