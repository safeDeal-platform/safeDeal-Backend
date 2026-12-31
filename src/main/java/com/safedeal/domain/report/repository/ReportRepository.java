package com.safedeal.domain.report.repository;

import com.safedeal.domain.report.entity.Report;
import com.safedeal.domain.report.entity.ReportReason;
import com.safedeal.domain.report.entity.ReportTargetType;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;

public interface ReportRepository extends JpaRepository<Report, Long>, ReportLockingRepository {

    Optional<Report> findByReporterIdAndTargetTypeAndTargetIdAndReasonCode(
            Long reporterId, ReportTargetType targetType, Long targetId, ReportReason reasonCode);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Report> findByPublicIdAndReporterId(String publicId, Long reporterId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Report r set r.status = com.safedeal.domain.report.entity.ReportStatus.CANCELLED, "
            + "r.updatedAt = :now "
            + "where r.id = :id and r.reporterId = :reporterId "
            + "and r.status = com.safedeal.domain.report.entity.ReportStatus.RECEIVED")
    int cancelByReporter(@Param("id") Long id, @Param("reporterId") Long reporterId,
                         @Param("now") Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Report r set r.status = com.safedeal.domain.report.entity.ReportStatus.RECEIVED, "
            + "r.detail = :detail, r.evidenceMessageId = :evidenceMessageId, "
            + "r.receivedAt = :now, r.updatedAt = :now "
            + "where r.id = :id "
            + "and r.status = com.safedeal.domain.report.entity.ReportStatus.CANCELLED")
    int reviveCancelled(@Param("id") Long id, @Param("detail") String detail,
                        @Param("evidenceMessageId") Long evidenceMessageId, @Param("now") Instant now);
}
