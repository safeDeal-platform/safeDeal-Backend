package com.safedeal.domain.report.service;

import com.safedeal.domain.listing.entity.Listing;
import com.safedeal.domain.report.ReportCreateIntegrationSupport;
import com.safedeal.domain.report.dto.ReportCreateRequest;
import com.safedeal.domain.report.entity.Report;
import com.safedeal.domain.report.entity.ReportReason;
import com.safedeal.domain.report.entity.ReportStatus;
import com.safedeal.domain.report.entity.ReportTargetType;
import com.safedeal.domain.report.exception.ReportErrorCode;
import com.safedeal.domain.user.entity.User;
import com.safedeal.global.exception.CommonErrorCode;
import com.safedeal.global.exception.ErrorCode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.awaitility.Awaitility.await;

class ReportTransactionContractTest extends ReportCreateIntegrationSupport {

    @Autowired
    ReportCommandService reportCommandService;

    @Autowired
    PlatformTransactionManager transactionManager;

    private User reporter;
    private User seller;
    private Listing listing;
    private ReportCreateRequest fraud;

    @BeforeEach
    void setUp() {
        reporter = user();
        seller = user();
        listing = activeListing(seller);
        fraud = listingRequest(listing, ReportReason.FRAUD, "허위 매물");
    }

    @Test
    @DisplayName("동시에 두 번 취소하면 뒤 요청은 앞 요청이 끝나길 기다렸다가, 이미 취소된 것을 보고 성공한다")
    void secondCancelWaitsForFirstAndSucceeds() throws Exception {
        String reportId = receive();
        Long id = onlyReport().getId();
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Throwable> second = new TransactionTemplate(transactionManager).execute(status -> {
                assertThat(reportRepository.cancelByReporter(id, reporter.getId(), clock.instant())).isEqualTo(1);
                Future<Throwable> waiting = pool.submit(
                        () -> catchThrowable(() -> reportCommandService.cancel(reporter.getId(), reportId)));
                await().atMost(Duration.ofSeconds(10)).until(this::anotherConnectionIsBlockedOnReports);
                return waiting;
            });

            assertThat(second.get(30, TimeUnit.SECONDS)).isNull();
        } finally {
            pool.shutdownNow();
        }
        assertThat(onlyReport().getStatus()).isEqualTo(ReportStatus.CANCELLED);
    }

    @Test
    @DisplayName("취소와 부활은 수정 시각(updated_at)도 그 시각으로 바꾼다")
    void cancelAndRevivalUpdateModifiedAt() {
        String reportId = receive();

        clock.advance(Duration.ofHours(1));
        Instant cancelledAt = clock.instant();
        reportCommandService.cancel(reporter.getId(), reportId);
        assertThat(onlyReport().getUpdatedAt()).isEqualTo(cancelledAt);

        clock.advance(Duration.ofHours(1));
        Instant revivedAt = clock.instant();
        receive();
        assertThat(onlyReport().getUpdatedAt()).isEqualTo(revivedAt);
    }

    @Test
    @DisplayName("같은 트랜잭션에서 취소나 부활 뒤에 다시 읽으면 옛 상태가 아니라 바뀐 상태가 보인다")
    void bulkUpdatesDoNotLeaveStaleEntity() {
        receive();
        Long id = onlyReport().getId();

        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            assertThat(statusOf(id)).isEqualTo(ReportStatus.RECEIVED);
            reportRepository.cancelByReporter(id, reporter.getId(), clock.instant());
            assertThat(statusOf(id)).isEqualTo(ReportStatus.CANCELLED);
            reportRepository.reviveCancelled(id, null, null, clock.instant());
            assertThat(statusOf(id)).isEqualTo(ReportStatus.RECEIVED);
        });
    }

    @Test
    @DisplayName("신고 대상 종류와 사유는 순서 번호가 아니라 이름으로 저장된다")
    void targetTypeAndReasonAreStoredByName() {
        receive();

        Map<String, Object> row = jdbcTemplate.queryForMap("SELECT target_type, reason_code FROM reports");

        assertThat(row).containsEntry("target_type", "LISTING").containsEntry("reason_code", "FRAUD");
    }

    @Test
    @DisplayName("중복 판정 키는 신고자로 시작하고, 관리자 큐와 대상별 조회용 인덱스가 있다")
    void indexColumnOrder() {
        assertThat(indexColumns(Report.UK_REPORTER_TARGET_REASON))
                .containsExactly("reporter_id", "target_type", "target_id", "reason_code");
        assertThat(indexColumns("idx_reports_queue")).containsExactly("status", "received_at");
        assertThat(indexColumns("idx_reports_target")).containsExactly("target_type", "target_id", "status");
    }

    @Test
    @DisplayName("제재된 매물은 판매자가 탈퇴했어도 404가 아니라 409(RPT007)다")
    void blockedListingIsCheckedBeforeSeller() {
        changeListingStatus("BLOCKED");
        jdbcTemplate.update("UPDATE users SET deleted_at = NOW(6) WHERE id = ?", seller.getId());

        assertThat(rejectionOf(fraud)).isEqualTo(ReportErrorCode.TARGET_ALREADY_SANCTIONED);
    }

    @Test
    @DisplayName("공개 전 매물은 판매자가 정지됐어도 409가 아니라 404(C002)다. 매물이 있다는 것을 알려 주지 않는다")
    void hiddenListingIsCheckedBeforeSeller() {
        changeListingStatus("DRAFT");
        changeStatus(seller, "SUSPENDED");

        assertThat(rejectionOf(fraud)).isEqualTo(CommonErrorCode.RESOURCE_NOT_FOUND);
    }

    @Test
    @DisplayName("정지된 신고자는 없는 매물을 신고해도 404가 아니라 403(C006)이다. 신고자를 가장 먼저 확인한다")
    void reporterIsCheckedBeforeTarget() {
        changeStatus(reporter, "SUSPENDED");
        ReportCreateRequest missing = new ReportCreateRequest(ReportTargetType.LISTING,
                publicIdGenerator.generate(), ReportReason.FRAUD, null, null);

        assertThat(rejectionOf(missing)).isEqualTo(CommonErrorCode.FORBIDDEN);
    }

    private String receive() {
        return reportCommandService.receive(reporter.getId(), fraud).reportId();
    }

    private ErrorCode rejectionOf(ReportCreateRequest request) {
        return errorCodeOf(catchThrowable(() -> reportCommandService.receive(reporter.getId(), request)));
    }

    private Report onlyReport() {
        List<Report> reports = reportRepository.findAll();
        assertThat(reports).hasSize(1);
        return reports.getFirst();
    }

    private ReportStatus statusOf(Long id) {
        return reportRepository.findById(id).orElseThrow().getStatus();
    }

    private void changeListingStatus(String status) {
        jdbcTemplate.update("UPDATE listings SET status = ? WHERE id = ?", status, listing.getId());
    }

    private List<String> indexColumns(String indexName) {
        return jdbcTemplate.queryForList("SELECT column_name FROM information_schema.STATISTICS "
                + "WHERE table_schema = DATABASE() AND table_name = 'reports' AND index_name = ? "
                + "ORDER BY seq_in_index", String.class, indexName);
    }

    private boolean anotherConnectionIsBlockedOnReports() {
        Integer blocked = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM information_schema.PROCESSLIST "
                + "WHERE ID <> CONNECTION_ID() AND COMMAND <> 'Sleep' AND LOWER(INFO) LIKE '%reports%'", Integer.class);
        return blocked != null && blocked > 0;
    }
}
