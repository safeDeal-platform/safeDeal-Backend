package com.safedeal.global.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.stream.IntStream;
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
        List<byte[]> decoded = tokens.stream().map(Base64.getUrlDecoder()::decode).toList();

        assertThat(tokens).doesNotHaveDuplicates();
        assertThat(decoded).allSatisfy(bytes -> assertThat(bytes).hasSize(32));
        assertThat(IntStream.range(0, 32)).allSatisfy(position ->
                assertThat(decoded.stream().map(bytes -> bytes[position]).distinct()).hasSizeGreaterThan(100));
        assertThat(ReflectionTestUtils.getField(SecureToken.class, "RANDOM")).isInstanceOf(SecureRandom.class);
    }
}
