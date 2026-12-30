package com.safedeal.domain.trust;

import com.safedeal.domain.trust.dto.TrustScoreChange;
import com.safedeal.domain.trust.entity.TrustReasonCode;
import com.safedeal.domain.trust.entity.TrustRefType;
import com.safedeal.domain.trust.entity.TrustScoreLog;
import com.safedeal.domain.trust.repository.TrustScoreLogRepository;
import com.safedeal.domain.trust.service.TrustScoreService;
import com.safedeal.domain.user.entity.User;
import com.safedeal.domain.user.repository.UserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles({"local", "test"})
@Testcontainers
class TrustScoreEngineTest {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0.36");

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.2-alpine")
            .withExposedPorts(6379);

    @DynamicPropertySource
    static void infra(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    private static final AtomicLong SEQ = new AtomicLong();

    private static final String DUMMY_HASH = "$2a$10$0123456789012345678901234567890123456789012345678901";

    @Autowired
    TrustScoreService trustScoreService;

    @Autowired
    TrustScoreLogRepository logRepository;

    @Autowired
    UserRepository userRepository;

    private User newUser() {
        long n = SEQ.incrementAndGet();
        return userRepository.save(User.createLocal("trust" + n + "@test.com", DUMMY_HASH, "신뢰" + n));
    }

    private User reload(User user) {
        return userRepository.findById(user.getId()).orElseThrow();
    }

    private List<TrustScoreLog> logsOf(User user) {
        return logRepository.findAll().stream()
                .filter(l -> l.getUserId().equals(user.getId()))
                .toList();
    }

    private TrustScoreChange trade(User user, long orderItemId, Long counterpartyId, String eventId) {
        return new TrustScoreChange(user.getId(), TrustReasonCode.TRADE_COMPLETED,
                TrustRefType.ORDER_ITEM, orderItemId, counterpartyId, eventId);
    }

    private TrustScoreChange sanction(User user, long reportId, String eventId) {
        return new TrustScoreChange(user.getId(), TrustReasonCode.REPORT_CONFIRMED,
                TrustRefType.REPORT, reportId, null, eventId);
    }


    @Test
    @DisplayName("거래완료는 +10을 더하고 반영 후 점수를 이력에 남긴다")
    void tradeCompletedAddsTen() {
        User user = newUser();

        trustScoreService.apply(trade(user, 1L, 99L, "evt-t-" + user.getId()));

        assertThat(reload(user).getTrustScore()).isEqualTo(TrustScore.INITIAL + 10);
        List<TrustScoreLog> logs = logsOf(user);
        assertThat(logs).hasSize(1);
        assertThat(logs.getFirst().getDelta()).isEqualTo(10);
        assertThat(logs.getFirst().getScoreAfter()).isEqualTo(TrustScore.INITIAL + 10);
        assertThat(logs.getFirst().getCounterpartyId()).isEqualTo(99L);
    }

    @Test
    @DisplayName("제재 확정은 -300을 적용하고 하한 보호를 해제한다")
    void sanctionReleasesFloor() {
        User user = newUser();

        trustScoreService.apply(sanction(user, 7L, "evt-s-" + user.getId()));

        User after = reload(user);
        assertThat(after.getTrustScore()).isEqualTo(200);
        assertThat(after.isReportedFlag()).isTrue();
    }

    @Test
    @DisplayName("후기 좋아요는 +3(표시 +0.3), 싫어요는 -5(표시 -0.5)를 반영한다 (2026-09-20 확정)")
    void reviewDeltasFollowPolicy() {
        User user = newUser();

        trustScoreService.apply(new TrustScoreChange(user.getId(), TrustReasonCode.REVIEW_LIKE,
                TrustRefType.ORDER_ITEM, 31L, null, "evt-rl-" + user.getId()));
        assertThat(reload(user).getTrustScore()).isEqualTo(TrustScore.INITIAL + 3);

        trustScoreService.apply(new TrustScoreChange(user.getId(), TrustReasonCode.REVIEW_DISLIKE,
                TrustRefType.ORDER_ITEM, 32L, null, "evt-rd-" + user.getId()));
        assertThat(reload(user).getTrustScore()).isEqualTo(TrustScore.INITIAL + 3 - 5);

        assertThat(logsOf(user)).extracting(TrustScoreLog::getDelta).containsExactlyInAnyOrder(3, -5);
    }

    @Test
    @DisplayName("제재 이력이 없으면 점수가 300 밑으로 내려가지 않는다")
    void protectedUserStopsAtFloor() {
        User user = newUser();
        int toFloor = (TrustScore.INITIAL - TrustScore.PROTECTED_FLOOR) / -TrustReasonCode.REVIEW_DISLIKE.delta();
        for (int i = 1; i <= toFloor + 5; i++) {
            trustScoreService.apply(new TrustScoreChange(user.getId(), TrustReasonCode.REVIEW_DISLIKE,
                    TrustRefType.ORDER_ITEM, (long) i, null, "evt-d-" + user.getId() + "-" + i));
        }

        User after = reload(user);
        assertThat(after.getTrustScore()).isEqualTo(TrustScore.PROTECTED_FLOOR);
        assertThat(after.isReportedFlag()).isFalse();
    }


    @Test
    @DisplayName("같은 eventId가 다시 오면 점수가 두 번 반영되지 않는다")
    void sameEventIdIsIgnored() {
        User user = newUser();
        String eventId = "evt-dup-" + user.getId();

        trustScoreService.apply(trade(user, 11L, 99L, eventId));
        trustScoreService.apply(trade(user, 11L, 99L, eventId));

        assertThat(reload(user).getTrustScore()).isEqualTo(TrustScore.INITIAL + 10);
        assertThat(logsOf(user)).hasSize(1);
    }

    @Test
    @DisplayName("eventId가 달라도 같은 사실이면 반영되지 않는다 (발행 측 재시도 방어)")
    void sameFactWithNewEventIdIsIgnored() {
        User user = newUser();

        trustScoreService.apply(trade(user, 12L, 99L, "evt-a-" + user.getId()));
        trustScoreService.apply(trade(user, 12L, 99L, "evt-b-" + user.getId()));

        assertThat(reload(user).getTrustScore()).isEqualTo(TrustScore.INITIAL + 10);
        assertThat(logsOf(user)).hasSize(1);
    }


    @Test
    @DisplayName("동일 상대와의 거래완료는 월 3회까지만 가산되고 초과분은 0점으로 남는다")
    void sameCounterpartyIsCappedAtThree() {
        User user = newUser();
        long counterparty = 12345L;

        for (int i = 1; i <= 5; i++) {
            trustScoreService.apply(trade(user, 100L + i, counterparty, "evt-c-" + user.getId() + "-" + i));
        }

        assertThat(reload(user).getTrustScore()).isEqualTo(TrustScore.INITIAL + 30);

        List<TrustScoreLog> logs = logsOf(user);
        assertThat(logs).hasSize(5);
        assertThat(logs.stream().filter(l -> l.getDelta() == 0).count()).isEqualTo(2);
    }

    @Test
    @DisplayName("상대가 다르면 한도에 걸리지 않는다")
    void differentCounterpartiesAreNotCapped() {
        User user = newUser();

        for (int i = 1; i <= 5; i++) {
            trustScoreService.apply(trade(user, 200L + i, 500L + i, "evt-f-" + user.getId() + "-" + i));
        }

        assertThat(reload(user).getTrustScore()).isEqualTo(TrustScore.INITIAL + 50);
    }

    @Test
    @DisplayName("거래완료에 상대가 없으면 거부한다 (계약 위반을 조용히 넘기지 않는다)")
    void tradeWithoutCounterpartyIsRejected() {
        User user = newUser();

        assertThatThrownBy(() ->
                trustScoreService.apply(trade(user, 300L, null, "evt-n-" + user.getId())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("counterpartyId");
    }


    @Test
    @DisplayName("제재로 풀린 하한은 이후 가산으로 300에 닿을 때 복원된다")
    void floorIsRestoredAfterRecovery() {
        User user = newUser();
        trustScoreService.apply(sanction(user, 21L, "evt-s1-" + user.getId()));
        assertThat(reload(user).getTrustScore()).isEqualTo(200);

        for (int i = 1; i <= 10; i++) {
            trustScoreService.apply(trade(user, 400L + i, 600L + i, "evt-r-" + user.getId() + "-" + i));
        }

        User after = reload(user);
        assertThat(after.getTrustScore()).isEqualTo(TrustScore.PROTECTED_FLOOR);
        assertThat(after.isReportedFlag()).isFalse();
    }

    @Test
    @DisplayName("제재 후에도 점수가 300 이상이면 그것만으로 하한이 복원되지는 않는다")
    void sanctionItselfDoesNotRestoreFloor() {
        User user = newUser();
        for (int i = 1; i <= 3; i++) {
            trustScoreService.apply(trade(user, 500L + i, 700L + i, "evt-u-" + user.getId() + "-" + i));
        }
        assertThat(reload(user).getTrustScore()).isEqualTo(530);

        trustScoreService.apply(sanction(user, 22L, "evt-s2-" + user.getId()));

        User after = reload(user);
        assertThat(after.getTrustScore()).isEqualTo(230);
        assertThat(after.isReportedFlag()).isTrue();
    }


    @Test
    @DisplayName("신뢰도는 계정 상태를 바꾸지 않는다 (TRS-6)")
    void trustDoesNotChangeAccountStatus() {
        User user = newUser();
        var before = reload(user).getStatus();

        trustScoreService.apply(sanction(user, 23L, "evt-st-" + user.getId()));

        assertThat(reload(user).getStatus()).isEqualTo(before);
    }
}
