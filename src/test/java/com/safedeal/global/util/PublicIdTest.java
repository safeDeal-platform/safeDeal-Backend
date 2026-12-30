package com.safedeal.global.util;

import com.github.f4b6a3.ulid.Ulid;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

class PublicIdTest {

    private static final int TIMESTAMP_CHARS = 10;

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
    @DisplayName("공개 식별자의 앞 10자는 만든 시각(밀리초)이라, 나중 밀리초에 만든 것이 글자 순서로도 뒤에 온다")
    void sortsByCreationMillisecond() {
        long started = System.currentTimeMillis();
        String earlier = PublicId.generate();
        long nextMillisecond = waitUntilAfter(createdAt(earlier));
        String later = PublicId.generate();
        long finished = System.currentTimeMillis();

        assertThat(createdAt(earlier)).isBetween(started, nextMillisecond - 1);
        assertThat(createdAt(later)).isBetween(nextMillisecond, finished);
        assertThat(later).isGreaterThan(earlier);
    }

    @Test
    @DisplayName("공개 식별자는 추측할 수 없는 난수를 써서 같은 순간에 많이 만들어도 겹치지 않는다")
    void neverRepeats() {
        assertThat(ids).doesNotHaveDuplicates();
        assertThat(IntStream.range(TIMESTAMP_CHARS, 26)).allSatisfy(position ->
                assertThat(ids.stream().map(id -> id.charAt(position)).distinct()).hasSize(32));
        assertThat(ReflectionTestUtils.getField(PublicId.class, "RANDOM")).isInstanceOf(SecureRandom.class);
    }

    private static long createdAt(String id) {
        return Ulid.getInstant(id).toEpochMilli();
    }

    private static long waitUntilAfter(long millisecond) {
        return await().pollDelay(Duration.ZERO).pollInterval(Duration.ofMillis(1)).atMost(Duration.ofSeconds(1))
                .until(System::currentTimeMillis, now -> now > millisecond);
    }
}
