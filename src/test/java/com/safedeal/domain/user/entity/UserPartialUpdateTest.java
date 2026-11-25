package com.safedeal.domain.user.entity;

import com.safedeal.domain.user.repository.UserRepository;
import com.safedeal.testsupport.IntegrationTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 로그인 시각 기록이 신뢰도 점수를 옛 값으로 덮지 않는지 고정한다 (TRS-M02).
 *
 * 로그인은 유저를 잠그지 않고 읽은 뒤 bcrypt(수백 ms)를 돌고 나서 last_login_at을 쓴다. 그 사이
 * 신뢰도 도메인이 점수를 커밋하면, 행 전체를 쓰는 UPDATE는 처음 읽은 점수로 되돌려 놓는다.
 */
class UserPartialUpdateTest extends IntegrationTestSupport {

    @Autowired UserRepository userRepository;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcTemplate jdbc;

    @Test
    @DisplayName("로그인 중에 다른 트랜잭션이 커밋한 신뢰도 점수를 로그인이 덮어쓰지 않는다")
    void markLoggedInKeepsConcurrentTrustScore() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        Long id = userRepository.save(User.createLocal(
                "partial-" + suffix + "@test.com", "x".repeat(60), "부분" + suffix)).getId();
        try {
            tx.executeWithoutResult(status -> {
                User user = userRepository.findById(id).orElseThrow();

                // 다른 스레드 = 다른 커넥션이라 이 트랜잭션과 별개로 바로 커밋된다(신뢰도 반영 역할).
                CompletableFuture.runAsync(() ->
                        jdbc.update("UPDATE users SET trust_score = 620 WHERE id = ?", id)).join();

                user.markLoggedIn(Instant.now());
            });

            Integer score = jdbc.queryForObject("SELECT trust_score FROM users WHERE id = ?", Integer.class, id);
            assertThat(score).isEqualTo(620);
            // 덮지 않는 것만큼 쓸 것은 쓰는지도 본다 — 바뀐 칸만 쓰다가 로그인 시각까지 빠뜨리면 안 된다.
            assertThat(jdbc.queryForObject("SELECT last_login_at FROM users WHERE id = ?", LocalDateTime.class, id)).isNotNull();
        } finally {
            userRepository.deleteById(id);
        }
    }
}
