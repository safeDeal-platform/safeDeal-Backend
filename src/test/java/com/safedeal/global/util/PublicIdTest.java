package com.safedeal.global.util;

import com.github.f4b6a3.ulid.Ulid;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class PublicIdTest {

    private static final int TIMESTAMP_CHARS = 10;
    private static final Instant SERVICE_START = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant FAR_FUTURE = Instant.parse("2100-01-01T00:00:00Z");

    private final List<String> ids = Stream.generate(PublicId::generate).limit(2_000).toList();

    @Test
    @DisplayName("공개 식별자는 26자이고 헷갈리는 글자 I·L·O·U를 쓰지 않는다")
    void usesTwentySixUnambiguousCharacters() {
        assertThat(ids).allSatisfy(id -> assertThat(id).hasSize(26));
        assertThat(ids.stream().flatMap(id -> id.substring(TIMESTAMP_CHARS).chars().mapToObj(Character::toString))
                .distinct().sorted().collect(Collectors.joining()))
                .isEqualTo("0123456789ABCDEFGHJKMNPQRSTVWXYZ");
    }

    @Test
    @DisplayName("공개 식별자의 앞 10자는 만든 시각이라 만든 순서대로 정렬된다")
    void startsWithCreationTime() {
        assertThat(ids).extracting(Ulid::getInstant)
                .allSatisfy(createdAt -> assertThat(createdAt).isBetween(SERVICE_START, FAR_FUTURE));
    }

    @Test
    @DisplayName("공개 식별자는 같은 순간에 많이 만들어도 겹치지 않는다")
    void neverRepeats() {
        assertThat(ids).doesNotHaveDuplicates();
    }
}
