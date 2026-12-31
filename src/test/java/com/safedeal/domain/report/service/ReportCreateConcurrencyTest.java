package com.safedeal.domain.report.service;

import com.safedeal.domain.listing.entity.Listing;
import com.safedeal.domain.report.ReportCreateIntegrationSupport;
import com.safedeal.domain.report.dto.ReportCreateRequest;
import com.safedeal.domain.report.dto.ReportCreateResponse;
import com.safedeal.domain.report.entity.ReportReason;
import com.safedeal.domain.report.entity.ReportStatus;
import com.safedeal.domain.report.exception.ReportErrorCode;
import com.safedeal.domain.report.repository.ReportDailyLimiter;
import com.safedeal.domain.user.entity.User;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.doAnswer;

class ReportCreateConcurrencyTest extends ReportCreateIntegrationSupport {

    @Autowired ReportCommandService reportCommandService;
    @MockitoSpyBean ReportDailyLimiter dailyLimiter;

    private User reporter;
    private Listing listing;
    private ReportCreateRequest fraud;

    @BeforeEach
    void setUp() {
        reporter = user();
        listing = activeListing(user());
        fraud = listingRequest(listing, ReportReason.FRAUD, "허위 매물");
    }

    private Callable<?> receive(ReportCreateRequest request) {
        return () -> reportCommandService.receive(reporter.getId(), request);
    }

    private String cancelledReportId() {
        ReportCreateResponse first = reportCommandService.receive(reporter.getId(), fraud);
        reportCommandService.cancel(reporter.getId(), first.reportId());
        return first.reportId();
    }

    private void assertOneSucceededOtherDuplicate(List<Object> outcomes) {
        assertThat(outcomes).filteredOn(o -> o instanceof ReportCreateResponse).hasSize(1);
        assertThat(outcomes).filteredOn(o -> !(o instanceof ReportCreateResponse))
                .singleElement()
                .satisfies(o -> assertThat(errorCodeOf(o)).isEqualTo(ReportErrorCode.DUPLICATE_ACTIVE_REPORT));
    }

    @Test
    @DisplayName("RPT-C37 같은 새 신고 2건이 둘 다 중복 판정을 통과한 뒤 INSERT하면 UNIQUE 충돌이 나고, 진 쪽은 재시도로 409(RPT001)를 받는다")
    void concurrentNewReportsCollideOnUniqueKey() throws Exception {
        CyclicBarrier bothPassedDuplicateCheck = new CyclicBarrier(2);
        doAnswer(invocation -> {
            bothPassedDuplicateCheck.await(10, TimeUnit.SECONDS);
            return invocation.callRealMethod();
        }).when(dailyLimiter).tryAcquire(any(), any());

        List<Object> outcomes = runConcurrently(List.of(receive(fraud), receive(fraud)));

        assertOneSucceededOtherDuplicate(outcomes);
        assertThat(reportRepository.findAll()).hasSize(1);
    }

    @RepeatedTest(5)
    @DisplayName("RPT-C38 취소된 신고를 동시에 2번 되살리면 하나만 201, 다른 하나는 409(RPT001)이고 RECEIVED 1행이다")
    void concurrentRevivals() throws Exception {
        String reportId = cancelledReportId();

        List<Object> outcomes = runConcurrently(List.of(receive(fraud), receive(fraud)));

        assertOneSucceededOtherDuplicate(outcomes);
        assertThat(outcomes).filteredOn(o -> o instanceof ReportCreateResponse).singleElement()
                .satisfies(o -> assertThat(((ReportCreateResponse) o).reportId()).isEqualTo(reportId));
        assertThat(reportRepository.findAll()).singleElement()
                .satisfies(r -> assertThat(r.getStatus()).isEqualTo(ReportStatus.RECEIVED));
    }

    @Test
    @DisplayName("RPT-C51 동시 부활에서 진 쪽은 잠금 재조회로 최신 상태(RECEIVED)를 보고, 하루 한도를 쓰기 전에 409(RPT001)로 끝난다 (Q2)")
    void losingRevivalDoesNotConsumeDailyLimit() throws Exception {
        cancelledReportId();
        clearInvocations(dailyLimiter);
        CountDownLatch aHoldsLock = new CountDownLatch(1);
        CountDownLatch bIsWaitingForLock = new CountDownLatch(1);
        AtomicInteger limiterCalls = new AtomicInteger();
        doAnswer(invocation -> {
            if (limiterCalls.incrementAndGet() == 1) {
                aHoldsLock.countDown();
                assertThat(bIsWaitingForLock.await(10, TimeUnit.SECONDS)).isTrue();
            }
            return invocation.callRealMethod();
        }).when(dailyLimiter).tryAcquire(any(), any());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Object> a = pool.submit(() -> outcomeOf(receive(fraud)));
            assertThat(aHoldsLock.await(10, TimeUnit.SECONDS)).isTrue();
            Future<Object> b = pool.submit(() -> outcomeOf(receive(fraud)));
            await().atMost(Duration.ofSeconds(10)).until(this::someoneIsWaitingForReportRowLock);
            bIsWaitingForLock.countDown();

            assertThat(a.get(30, TimeUnit.SECONDS)).isInstanceOf(ReportCreateResponse.class);
            assertThat(errorCodeOf(b.get(30, TimeUnit.SECONDS))).isEqualTo(ReportErrorCode.DUPLICATE_ACTIVE_REPORT);
        } finally {
            pool.shutdownNow();
        }

        verify(dailyLimiter, times(1)).tryAcquire(eq(reporter.getId()), any());
        assertThat(redisTemplate.opsForValue().get(todayLimitKey())).as("최초 접수 1 + 부활 성공 1").isEqualTo("2");
    }

    private static Object outcomeOf(Callable<?> task) {
        try {
            return task.call();
        } catch (Exception e) {
            return e;
        }
    }

    private boolean someoneIsWaitingForReportRowLock() {
        Integer waiting = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.PROCESSLIST "
                        + "WHERE ID <> CONNECTION_ID() AND LOWER(INFO) LIKE '%from reports%for update%'",
                Integer.class);
        return waiting != null && waiting > 0;
    }

    private String todayLimitKey() {
        String kstDate = LocalDate.ofInstant(clock.instant(), ZoneId.of("Asia/Seoul"))
                .format(DateTimeFormatter.BASIC_ISO_DATE);
        return "rate:v1:" + reporter.getId() + ":report:" + kstDate;
    }

    @Test
    @DisplayName("RPT-C39 부활과 취소가 동시에 와도 500 없이 둘 다 끝나고 최종 상태는 RECEIVED 또는 CANCELLED 하나다 (500 없음과 최종 상태 일관성만 검증)")
    void revivalAndCancelEndWithoutErrorAndConsistentState() throws Exception {
        String reportId = cancelledReportId();
        Callable<?> cancel = () -> {
            reportCommandService.cancel(reporter.getId(), reportId);
            return "cancelled";
        };

        List<Object> outcomes = runConcurrently(List.of(receive(fraud), cancel));

        assertThat(outcomes.get(0)).isInstanceOf(ReportCreateResponse.class);
        assertThat(outcomes.get(1)).isEqualTo("cancelled");
        assertThat(reportRepository.findAll()).singleElement()
                .satisfies(r -> assertThat(r.getStatus()).isIn(ReportStatus.RECEIVED, ReportStatus.CANCELLED));
    }

    @Test
    @DisplayName("RPT-C40 CLK-05 오늘 10건을 이미 쓴 신고자의 11·12번째 신고가 동시에 오면 둘 다 429(RPT003)이고 저장되지 않는다 - 한국 자정 직전에도")
    void eleventhAndTwelfthConcurrentlyAreBothRejected() throws Exception {
        clock.set(Instant.parse("2026-11-15T23:59:00+09:00"));
        for (int i = 0; i < 10; i++) {
            assertThat(dailyLimiter.tryAcquire(reporter.getId(), clock.instant())).isTrue();
        }

        List<Object> outcomes = runConcurrently(List.of(
                receive(fraud), receive(listingRequest(listing, ReportReason.SPAM, null))));

        assertThat(outcomes).allSatisfy(o ->
                assertThat(errorCodeOf(o)).isEqualTo(ReportErrorCode.DAILY_REPORT_LIMIT_EXCEEDED));
        assertThat(reportRepository.findAll()).isEmpty();
    }
}
