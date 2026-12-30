package com.safedeal.domain.report.service;

import com.safedeal.domain.report.dto.ReportCreateRequest;
import com.safedeal.domain.report.dto.ReportCreateResponse;
import com.safedeal.domain.report.entity.Report;
import com.safedeal.domain.report.entity.ReportStatus;
import com.safedeal.domain.report.repository.ReportRepository;
import com.safedeal.global.exception.BusinessException;
import com.safedeal.global.exception.CommonErrorCode;
import com.safedeal.global.util.UniqueViolations;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;

@Service
@RequiredArgsConstructor
public class ReportCommandService {

    private final ReportRepository reportRepository;
    private final ReportCreator reportCreator;
    private final Clock clock;

    public ReportCreateResponse receive(Long reporterId, ReportCreateRequest request) {
        try {
            return attemptReceive(reporterId, request);
        } catch (DataIntegrityViolationException e) {
            if (!UniqueViolations.causedBy(e, Report.UK_REPORTER_TARGET_REASON)) {
                throw e;
            }
            return attemptReceive(reporterId, request);
        }
    }

    private ReportCreateResponse attemptReceive(Long reporterId, ReportCreateRequest request) {
        try {
            return reportCreator.receive(reporterId, request);
        } catch (PessimisticLockingFailureException e) {
            throw new BusinessException(CommonErrorCode.CONCURRENT_MODIFICATION);
        }
    }

    @Transactional
    public void cancel(Long reporterId, String reportPublicId) {
        Report report = reportRepository.findByPublicIdAndReporterId(reportPublicId, reporterId)
                .orElseThrow(ReportCommandService::notFound);

        if (report.getStatus() == ReportStatus.CANCELLED) {
            return;
        }
        if (!report.getStatus().canTransitionTo(ReportStatus.CANCELLED)) {
            throw notCancellable();
        }
        int updated = reportRepository.cancelByReporter(report.getId(), reporterId, Instant.now(clock));
        if (updated == 0) {
            boolean alreadyCancelled = reportRepository.findByPublicIdAndReporterId(reportPublicId, reporterId)
                    .map(r -> r.getStatus() == ReportStatus.CANCELLED)
                    .orElse(false);
            if (!alreadyCancelled) {
                throw notCancellable();
            }
        }
    }

    private static BusinessException notCancellable() {
        return new BusinessException(CommonErrorCode.CONFLICT, "이미 검토가 시작되었거나 처리된 신고는 취소할 수 없습니다.");
    }

    private static BusinessException notFound() {
        return new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND, "신고를 찾을 수 없습니다.");
    }
}
