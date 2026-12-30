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
    @DisplayName("알려진 한계: 발음 기호만 다른 이메일을 아직 같은 값으로 합치지 않는다 (해결은 #46으로 미룸)")
    void doesNotMergeAccentVariantsYet() {
        assertThat(EmailNormalizer.normalize("minsu@gmaïl.com")).isEqualTo("minsu@gmaïl.com");
    }
}
