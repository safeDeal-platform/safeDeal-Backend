package com.safedeal.global.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Base64;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class SecureTokenTest {

    private final List<String> tokens = Stream.generate(SecureToken::generate).limit(1_000).toList();

    @Test
    @DisplayName("메일 링크 토큰은 주소에 그대로 실을 수 있는 글자만 쓴다 (AUTH-6·AUTH-7)")
    void usesOnlyUrlSafeCharacters() {
        assertThat(tokens).allMatch(token -> token.matches("[A-Za-z0-9_-]+"));
    }

    @Test
    @DisplayName("메일 링크 토큰은 추측할 수 없도록 256비트이고 겹치지 않는다 (AUTH-6·AUTH-7)")
    void carriesTwoHundredFiftySixRandomBits() {
        assertThat(tokens).allSatisfy(token -> assertThat(Base64.getUrlDecoder().decode(token)).hasSize(32));
        assertThat(tokens).doesNotHaveDuplicates();
    }
}
