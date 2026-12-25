package com.safedeal.global.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class EmailNormalizerTest {

    @ParameterizedTest
    @ValueSource(strings = {"minsu@test.com", "MINSU@TEST.COM", "  Minsu@Test.com\t"})
    @DisplayName("대소문자와 앞뒤 공백만 다른 이메일은 같은 값이 된다 (AUTH-1·AUTH-2)")
    void sameAccountBecomesSameValue(String email) {
        assertThat(EmailNormalizer.normalize(email)).isEqualTo("minsu@test.com");
    }

    @Test
    @DisplayName("발음 기호가 다른 이메일은 다른 값으로 남긴다 (#46)")
    void keepsAccentVariantsApart() {
        assertThat(EmailNormalizer.normalize("minsu@gmaïl.com")).isEqualTo("minsu@gmaïl.com");
    }
}
