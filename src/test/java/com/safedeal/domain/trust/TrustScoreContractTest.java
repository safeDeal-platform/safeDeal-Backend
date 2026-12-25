package com.safedeal.domain.trust;

import com.safedeal.domain.trust.dto.TrustScoreChange;
import com.safedeal.domain.trust.entity.TrustReasonCode;
import com.safedeal.domain.trust.entity.TrustRefType;
import com.safedeal.domain.trust.entity.TrustScoreLog;
import com.safedeal.domain.trust.repository.TrustScoreLogRepository;
import com.safedeal.domain.trust.service.TrustScoreService;
import com.safedeal.domain.user.entity.User;
import com.safedeal.domain.user.repository.UserRepository;
import com.safedeal.testsupport.IntegrationTestSupport;
import jakarta.persistence.Column;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TrustScoreContractTest extends IntegrationTestSupport {

    private static final Long COUNTERPARTY = 12345L;
    private static final int CONCURRENCY = 8;

    @Autowired
    TrustScoreService trustScoreService;

    @Autowired
    TrustScoreLogRepository logRepository;

    @Autowired
    UserRepository userRepository;

    @Autowired
    JdbcTemplate jdbcTemplate;

    private final List<Long> createdUserIds = new ArrayList<>();

    @AfterEach
    void removeCreatedRows() {
        createdUserIds.forEach(id -> {
            jdbcTemplate.update("DELETE FROM trust_score_logs WHERE user_id = ?", id);
            jdbcTemplate.update("DELETE FROM users WHERE id = ?", id);
        });
    }

    @Test
    @DisplayName("없는 사용자의 점수 변동은 예외도 이력도 없이 버린다")
    void unknownUserIsSkipped() {
        long unknownUserId = Long.MAX_VALUE;

        assertThatCode(() -> trustScoreService.apply(trade(unknownUserId, 1L, COUNTERPARTY, "unknown-user")))
                .doesNotThrowAnyException();

        assertThat(logRepository.existsByEventId("unknown-user")).isFalse();
    }

    @Test
    @DisplayName("상한에 막히면 이력에는 정해진 +10이 아니라 실제로 오른 만큼만 남긴다")
    void logKeepsActuallyAppliedDelta() {
        Long userId = userWithScore(995);

        trustScoreService.apply(trade(userId, 1L, COUNTERPARTY, eventId(userId, 1)));

        assertThat(jdbcTemplate.queryForMap(
                "SELECT delta, score_after FROM trust_score_logs WHERE user_id = ?", userId))
                .isEqualTo(Map.of("delta", 5, "score_after", 1000));
    }

    @Test
    @DisplayName("제재를 받고도 300 이상이면 하한 보호가 풀린 채로 남고, 다음 가산에서 복원된다")
    void sanctionAboveFloorKeepsProtectionReleased() {
        Long userId = userWithScore(900);

        trustScoreService.apply(new TrustScoreChange(userId, TrustReasonCode.REPORT_CONFIRMED,
                TrustRefType.REPORT, 1L, null, eventId(userId, 1)));

        User sanctioned = userRepository.findById(userId).orElseThrow();
        assertThat(sanctioned.getTrustScore()).isEqualTo(600);
        assertThat(sanctioned.isReportedFlag()).isTrue();

        trustScoreService.apply(trade(userId, 2L, COUNTERPARTY, eventId(userId, 2)));

        User recovered = userRepository.findById(userId).orElseThrow();
        assertThat(recovered.getTrustScore()).isEqualTo(610);
        assertThat(recovered.isReportedFlag()).isFalse();
    }

    @Test
    @DisplayName("동일 상대 한도는 이번 달에 실제로 가산된 횟수만 센다")
    void capCountsOnlyGrantedThisMonth() {
        Long userId = userWithScore(500);
        for (int i = 1; i <= 4; i++) {
            trustScoreService.apply(trade(userId, i, COUNTERPARTY, eventId(userId, i)));
        }
        assertThat(grantedSinceEpoch(userId)).isEqualTo(3);

        jdbcTemplate.update("UPDATE trust_score_logs SET created_at = '2026-01-15 00:00:00' WHERE user_id = ?", userId);
        trustScoreService.apply(trade(userId, 5L, COUNTERPARTY, eventId(userId, 5)));

        assertThat(userRepository.findById(userId).orElseThrow().getTrustScore()).isEqualTo(540);
    }

    @Test
    @DisplayName("월 한도의 시작은 UTC 기준 이번 달 1일 0시다")
    void capStartsAtUtcStartOfCurrentMonth() {
        TrustScoreLogRepository logs = mock(TrustScoreLogRepository.class);
        UserRepository users = mock(UserRepository.class);
        when(users.findForTrustScoreUpdate(42L)).thenReturn(Optional.of(
                User.createLocal("trust-utc@test.com", "unused", "신뢰")));

        Instant monthStartBefore = utcMonthStart();
        new TrustScoreService(logs, users).apply(trade(42L, 1L, COUNTERPARTY, "utc-1"));
        Instant monthStartAfter = utcMonthStart();

        ArgumentCaptor<Instant> since = ArgumentCaptor.forClass(Instant.class);
        verify(logs).countGrantedSince(any(), any(), any(), since.capture());
        assertThat(since.getValue()).isIn(monthStartBefore, monthStartAfter);
    }

    @Test
    @DisplayName("같은 이벤트가 동시에 여러 번 와도 오류 없이 한 번만 반영한다")
    void sameEventAtTheSameTimeIsAppliedOnce() throws Exception {
        Long userId = userWithScore(500);

        applyConcurrently(i -> trade(userId, 1L, COUNTERPARTY, eventId(userId, 1)));

        assertThat(userRepository.findById(userId).orElseThrow().getTrustScore()).isEqualTo(510);
    }

    @Test
    @DisplayName("서로 다른 거래가 동시에 와도 점수가 하나도 사라지지 않는다")
    void differentEventsAtTheSameTimeAreAllApplied() throws Exception {
        Long userId = userWithScore(500);

        applyConcurrently(i -> trade(userId, i, COUNTERPARTY + i, eventId(userId, i)));

        assertThat(userRepository.findById(userId).orElseThrow().getTrustScore()).isEqualTo(580);
    }

    @Test
    @DisplayName("DB도 같은 eventId와 같은 사실의 중복 저장을 각각 막는다")
    void databaseRejectsDuplicates() {
        Long userId = userWithScore(500);
        logRepository.saveAndFlush(log(userId, 1L, eventId(userId, 1)));

        assertThatThrownBy(() -> logRepository.saveAndFlush(log(userId, 2L, eventId(userId, 1))))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("uk_trust_log_event");
        assertThatThrownBy(() -> logRepository.saveAndFlush(log(userId, 1L, eventId(userId, 2))))
                .isInstanceOf(DataIntegrityViolationException.class).hasMessageContaining("uk_trust_log_fact");
    }

    @Test
    @DisplayName("이력의 모든 컬럼은 저장한 뒤 고칠 수 없다")
    void logColumnsAreNotUpdatable() {
        assertThat(Arrays.stream(TrustScoreLog.class.getDeclaredFields())
                .filter(field -> field.isAnnotationPresent(Column.class)))
                .isNotEmpty()
                .allSatisfy(field -> assertThat(field.getAnnotation(Column.class).updatable())
                        .as(field.getName()).isFalse());
    }

    private static Instant utcMonthStart() {
        return OffsetDateTime.now(ZoneOffset.UTC).withDayOfMonth(1).truncatedTo(ChronoUnit.DAYS).toInstant();
    }

    private void applyConcurrently(IntFunction<TrustScoreChange> change) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(CONCURRENCY);
        CountDownLatch ready = new CountDownLatch(CONCURRENCY);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<?>> results = new ArrayList<>();
            for (int i = 1; i <= CONCURRENCY; i++) {
                TrustScoreChange each = change.apply(i);
                results.add(pool.submit(() -> {
                    ready.countDown();
                    assertThat(start.await(10, TimeUnit.SECONDS)).isTrue();
                    trustScoreService.apply(each);
                    return null;
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (Future<?> result : results) {
                result.get(30, TimeUnit.SECONDS);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private Long userWithScore(int score) {
        String unique = UUID.randomUUID().toString().substring(0, 8);
        Long id = userRepository.saveAndFlush(
                User.createLocal("trust-" + unique + "@test.com", "unused", "신뢰" + unique)).getId();
        createdUserIds.add(id);
        jdbcTemplate.update("UPDATE users SET trust_score = ? WHERE id = ?", score, id);
        return id;
    }

    private long grantedSinceEpoch(Long userId) {
        return logRepository.countGrantedSince(
                userId, COUNTERPARTY, TrustReasonCode.TRADE_COMPLETED, Instant.EPOCH);
    }

    private static TrustScoreLog log(Long userId, long refId, String eventId) {
        return TrustScoreLog.record(userId, TrustReasonCode.TRADE_COMPLETED, TrustRefType.ORDER_ITEM,
                refId, 10, 510, COUNTERPARTY, eventId);
    }

    private static TrustScoreChange trade(Long userId, long refId, Long counterpartyId, String eventId) {
        return new TrustScoreChange(userId, TrustReasonCode.TRADE_COMPLETED, TrustRefType.ORDER_ITEM,
                refId, counterpartyId, eventId);
    }

    private static String eventId(Long userId, int sequence) {
        return "contract-" + userId + "-" + sequence;
    }
}
