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
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

class UserPartialUpdateTest extends IntegrationTestSupport {

    @Autowired UserRepository userRepository;
    @Autowired TransactionTemplate tx;
    @Autowired JdbcTemplate jdbc;

    @Test
    @DisplayName("로그인 중에 다른 트랜잭션이 커밋한 신뢰도 점수·신고 표시·비밀번호를 로그인이 덮어쓰지 않는다 (TRS-M02)")
    void markLoggedInKeepsConcurrentChanges() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String newPasswordHash = "y".repeat(60);
        Instant loginAt = Instant.parse("2026-01-02T03:04:05Z");
        Long id = userRepository.save(User.createLocal(
                "partial-" + suffix + "@test.com", "x".repeat(60), "부분" + suffix)).getId();
        try {
            tx.executeWithoutResult(status -> {
                User user = userRepository.findById(id).orElseThrow();

                CompletableFuture.runAsync(() -> jdbc.update(
                                "UPDATE users SET trust_score = 620, reported_flag = true, password_hash = ? WHERE id = ?",
                                newPasswordHash, id))
                        .orTimeout(10, TimeUnit.SECONDS).join();

                user.markLoggedIn(loginAt);
            });

            Map<String, Object> saved = jdbc.queryForMap(
                    "SELECT trust_score, reported_flag, password_hash FROM users WHERE id = ?", id);
            assertThat(saved).containsEntry("trust_score", 620)
                    .containsEntry("reported_flag", true)
                    .containsEntry("password_hash", newPasswordHash);
            assertThat(jdbc.queryForObject("SELECT last_login_at FROM users WHERE id = ?", LocalDateTime.class, id))
                    .isEqualTo(LocalDateTime.ofInstant(loginAt, ZoneOffset.UTC));
        } finally {
            userRepository.deleteById(id);
        }
    }
}
