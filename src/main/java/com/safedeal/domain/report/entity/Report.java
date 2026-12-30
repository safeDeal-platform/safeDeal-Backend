package com.safedeal.domain.report.entity;

import com.safedeal.domain.report.exception.ReportErrorCode;
import com.safedeal.global.entity.MutableEntity;
import com.safedeal.global.exception.BusinessException;
import com.safedeal.global.exception.CommonErrorCode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(
        name = "reports",
        uniqueConstraints = {
                @UniqueConstraint(name = Report.UK_PUBLIC_ID, columnNames = "public_id"),
                @UniqueConstraint(name = Report.UK_REPORTER_TARGET_REASON,
                        columnNames = {"reporter_id", "target_type", "target_id", "reason_code"})
        },
        indexes = {
                @Index(name = "idx_reports_queue", columnList = "status, received_at"),
                @Index(name = "idx_reports_target", columnList = "target_type, target_id, status")
        }
)
public class Report extends MutableEntity {

    public static final String UK_PUBLIC_ID = "uk_reports_public_id";
    public static final String UK_REPORTER_TARGET_REASON = "uk_reports_reporter_target_reason";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "public_id", nullable = false, length = 26, updatable = false)
    private String publicId;

    @Column(name = "reporter_id", nullable = false, updatable = false)
    private Long reporterId;

    @Enumerated(EnumType.STRING)
    @Column(name = "target_type", nullable = false, length = 20, updatable = false)
    private ReportTargetType targetType;

    @Column(name = "target_id", nullable = false, updatable = false)
    private Long targetId;

    @Column(name = "target_public_id", nullable = false, length = 26, updatable = false)
    private String targetPublicId;

    @Column(name = "accused_user_id", nullable = false, updatable = false)
    private Long accusedUserId;

    @Enumerated(EnumType.STRING)
    @Column(name = "reason_code", nullable = false, length = 30, updatable = false)
    private ReportReason reasonCode;

    private static final int DETAIL_MAX_LENGTH = 1000;

    @Column(length = DETAIL_MAX_LENGTH)
    private String detail;

    @Column(name = "evidence_message_id")
    private Long evidenceMessageId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ReportStatus status;

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt;

    @Column(name = "handled_by")
    private Long handledBy;

    @Column(name = "handled_at")
    private Instant handledAt;

    @Column(name = "admin_memo", length = 1000)
    private String adminMemo;

    private Report(String publicId, Long reporterId, ReportTargetType targetType, Long targetId,
                   String targetPublicId, Long accusedUserId, ReportReason reasonCode,
                   String detail, Long evidenceMessageId, Instant now) {
        this.publicId = publicId;
        this.reporterId = reporterId;
        this.targetType = targetType;
        this.targetId = targetId;
        this.targetPublicId = targetPublicId;
        this.accusedUserId = accusedUserId;
        this.reasonCode = reasonCode;
        this.detail = detail;
        this.evidenceMessageId = evidenceMessageId;
        this.status = ReportStatus.RECEIVED;
        this.receivedAt = now;
    }

    public static Report receive(String publicId, Long reporterId, ReportTargetType targetType,
                                 Long targetId, String targetPublicId, Long accusedUserId,
                                 ReportReason reasonCode, String detail, Long evidenceMessageId,
                                 Instant now) {
        if (!reasonCode.allowsFor(targetType)) {
            throw new BusinessException(ReportErrorCode.REASON_NOT_ALLOWED_FOR_TARGET);
        }
        if (targetType == ReportTargetType.CHAT && evidenceMessageId == null) {
            throw new BusinessException(ReportErrorCode.INVALID_EVIDENCE_MESSAGE);
        }
        if (targetType == ReportTargetType.LISTING && evidenceMessageId != null) {
            throw new BusinessException(CommonErrorCode.INVALID_INPUT, "매물 신고에는 증거 메시지를 지정할 수 없습니다.");
        }
        if (detail != null && detail.length() > DETAIL_MAX_LENGTH) {
            throw new BusinessException(CommonErrorCode.INVALID_INPUT, "신고 상세 내용은 1,000자 이하여야 합니다.");
        }
        return new Report(publicId, reporterId, targetType, targetId, targetPublicId,
                accusedUserId, reasonCode, normalizeDetail(detail), evidenceMessageId, now);
    }

    private static String normalizeDetail(String detail) {
        return detail == null || detail.isBlank() ? null : detail;
    }
}
