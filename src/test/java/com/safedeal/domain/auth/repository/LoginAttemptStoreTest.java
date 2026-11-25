package com.safedeal.domain.auth.repository;

import com.safedeal.testsupport.IntegrationTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 로그인 잠금의 지수 백오프(정책 AUTH-8 "5회 실패 시 지수 백오프, 최대 15분")를 실제 Redis로 고정한다.
 *
 * 잠금이 끝나기를 실제로 기다릴 수 없어 잠금 키를 지워 "풀린 순간"을 만든다. 키 이름이 바뀌면
 * 지우기(delete)가 false를 돌려 먼저 실패하므로, 테스트가 엉뚱한 키를 보고 조용히 통과하지 않는다.
 */
class LoginAttemptStoreTest extends IntegrationTestSupport {

    private static final String IP = "10.0.0.1";

    @Autowired LoginAttemptStore store;
    @Autowired StringRedisTemplate redisTemplate;

    @Test
    @DisplayName("잠금이 풀린 뒤 또 틀리면 잠금 시간이 1→2→4→8→15분으로 늘고 15분에서 멈춘다")
    void lockEscalatesAfterEachUnlock() {
        String account = "acct-" + UUID.randomUUID();
        String lockKey = "auth:login-lock:v1:" + account + ":" + IP;
        String countKey = "auth:login-fail:v1:" + account + ":" + IP;
        for (int attempt = 1; attempt <= 4; attempt++) {
            store.recordFailure(account, IP);
        }
        assertThat(store.isLocked(account, IP)).isFalse();

        for (long minutes : new long[]{1, 2, 4, 8, 15, 15}) {
            store.recordFailure(account, IP);

            assertThat(store.isLocked(account, IP)).isTrue();
            assertThat(redisTemplate.getExpire(lockKey, TimeUnit.SECONDS))
                    .as("%d분 잠금", minutes)
                    .isBetween(minutes * 60 - 5, minutes * 60);

            // 횟수는 가장 긴 잠금(15분)보다 오래 살아야 한다. 같이 사라지면 원래 결함(1분 상한)이 돌아온다.
            assertThat(redisTemplate.getExpire(countKey, TimeUnit.SECONDS)).isGreaterThan(15 * 60L);

            // 잠금이 끝난 순간. 실패 횟수는 남아 있어야 다음 실패가 더 길게 잠긴다.
            assertThat(redisTemplate.delete(lockKey)).isTrue();
            assertThat(store.isLocked(account, IP)).isFalse();
        }
    }

    @Test
    @DisplayName("로그인 성공(clear)은 실패 횟수와 잠금을 함께 지운다")
    void clearResetsCountAndLock() {
        String account = "acct-" + UUID.randomUUID();
        for (int attempt = 1; attempt <= 5; attempt++) {
            store.recordFailure(account, IP);
        }
        assertThat(store.isLocked(account, IP)).isTrue();

        store.clear(account, IP);

        assertThat(store.isLocked(account, IP)).isFalse();
        // 횟수가 남았다면 이 한 번으로 6회가 되어 다시 잠긴다.
        store.recordFailure(account, IP);
        assertThat(store.isLocked(account, IP)).isFalse();
    }
}
