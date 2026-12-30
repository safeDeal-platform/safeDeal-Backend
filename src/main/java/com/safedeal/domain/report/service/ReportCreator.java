package com.safedeal.domain.report.service;

import com.safedeal.domain.auth.exception.AuthErrorCode;
import com.safedeal.domain.chat.entity.ChatRoom;
import com.safedeal.domain.chat.repository.ChatMessageRepository;
import com.safedeal.domain.chat.repository.ChatRoomRepository;
import com.safedeal.domain.listing.entity.Listing;
import com.safedeal.domain.listing.entity.ListingStatus;
import com.safedeal.domain.listing.repository.ListingRepository;
import com.safedeal.domain.report.dto.ReportCreateRequest;
import com.safedeal.domain.report.dto.ReportCreateResponse;
import com.safedeal.domain.report.entity.Report;
import com.safedeal.domain.report.entity.ReportStatus;
import com.safedeal.domain.report.entity.ReportTargetType;
import com.safedeal.domain.report.exception.ReportErrorCode;
import com.safedeal.domain.report.repository.ReportDailyLimiter;
import com.safedeal.domain.report.repository.ReportRepository;
import com.safedeal.domain.user.entity.User;
import com.safedeal.domain.user.entity.UserStatus;
import com.safedeal.domain.user.repository.UserRepository;
import com.safedeal.global.exception.BusinessException;
import com.safedeal.global.exception.CommonErrorCode;
import com.safedeal.global.util.PublicIdGenerator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;

@Service
@RequiredArgsConstructor
public class ReportCreator {

    private final ReportRepository reportRepository;
    private final ListingRepository listingRepository;
    private final ChatRoomRepository chatRoomRepository;
    private final ChatMessageRepository chatMessageRepository;
    private final UserRepository userRepository;
    private final ReportDailyLimiter dailyLimiter;
    private final PublicIdGenerator publicIdGenerator;
    private final Clock clock;

    private record Target(Long id, String publicId, Long accusedUserId) {
    }

    @Transactional
    public ReportCreateResponse receive(Long reporterId, ReportCreateRequest request) {
        requireActiveReporter(reporterId);
        Target target = request.targetType() == ReportTargetType.LISTING
                ? listingTarget(reporterId, request.targetId())
                : chatTarget(reporterId, request.targetId(), request.evidenceMessageId());

        Instant now = Instant.now(clock);
        Report candidate = Report.receive(publicIdGenerator.generate(), reporterId, request.targetType(),
                target.id(), target.publicId(), target.accusedUserId(), request.reasonCode(),
                request.detail(), request.evidenceMessageId(), now);

        Report existing = reportRepository.findByReporterIdAndTargetTypeAndTargetIdAndReasonCode(
                reporterId, request.targetType(), target.id(), request.reasonCode()).orElse(null);
        if (existing == null) {
            acquireDailyLimit(reporterId, now);
            Report saved = reportRepository.save(candidate);
            return new ReportCreateResponse(saved.getPublicId(), saved.getStatus(), saved.getReceivedAt());
        }
        return revive(existing, candidate);
    }

    private ReportCreateResponse revive(Report existing, Report candidate) {
        rejectUnlessCancelled(existing);
        Report locked = reportRepository.refreshForUpdate(existing);
        rejectUnlessCancelled(locked);

        Instant now = Instant.now(clock);
        acquireDailyLimit(candidate.getReporterId(), now);
        int updated = reportRepository.reviveCancelled(
                locked.getId(), candidate.getDetail(), candidate.getEvidenceMessageId(), now);
        if (updated == 0) {
            throw new BusinessException(ReportErrorCode.DUPLICATE_ACTIVE_REPORT);
        }
        return new ReportCreateResponse(locked.getPublicId(), ReportStatus.RECEIVED, now);
    }

    private static void rejectUnlessCancelled(Report report) {
        switch (report.getStatus()) {
            case CANCELLED -> {
            }
            case RESOLVED, REJECTED -> throw new BusinessException(ReportErrorCode.REPORT_ALREADY_CLOSED);
            default -> throw new BusinessException(ReportErrorCode.DUPLICATE_ACTIVE_REPORT);
        }
    }

    private void acquireDailyLimit(Long reporterId, Instant now) {
        if (!dailyLimiter.tryAcquire(reporterId, now)) {
            throw new BusinessException(ReportErrorCode.DAILY_REPORT_LIMIT_EXCEEDED);
        }
    }

    private void requireActiveReporter(Long reporterId) {
        User reporter = userRepository.findByIdAndDeletedAtIsNull(reporterId)
                .orElseThrow(() -> new BusinessException(AuthErrorCode.INVALID_TOKEN));
        if (reporter.getStatus() != UserStatus.ACTIVE) {
            throw new BusinessException(CommonErrorCode.FORBIDDEN, "이용이 제한된 계정은 신고할 수 없습니다.");
        }
    }

    private Target listingTarget(Long reporterId, String listingPublicId) {
        Listing listing = listingRepository.findByPublicIdAndDeletedAtIsNull(listingPublicId)
                .orElseThrow(() -> notFound("매물을 찾을 수 없습니다."));
        if (listing.isOwnedBy(reporterId)) {
            throw new BusinessException(ReportErrorCode.SELF_REPORT_NOT_ALLOWED);
        }
        if (listing.getStatus() == ListingStatus.BLOCKED) {
            throw new BusinessException(ReportErrorCode.TARGET_ALREADY_SANCTIONED);
        }
        if (!listing.isViewable()) {
            throw notFound("매물을 찾을 수 없습니다.");
        }
        requireReportableAccused(listing.getSellerId());
        return new Target(listing.getId(), listing.getPublicId(), listing.getSellerId());
    }

    private Target chatTarget(Long reporterId, String roomPublicId, Long evidenceMessageId) {
        ChatRoom room = chatRoomRepository.findByPublicIdAndParticipant(roomPublicId, reporterId)
                .orElseThrow(() -> notFound("채팅방을 찾을 수 없습니다."));
        Long partnerId = room.isBuyer(reporterId) ? room.getSellerId() : room.getBuyerId();
        requireReportableAccused(partnerId);
        if (evidenceMessageId == null
                || !chatMessageRepository.existsByIdAndRoomIdAndSenderId(evidenceMessageId, room.getId(), partnerId)) {
            throw new BusinessException(ReportErrorCode.INVALID_EVIDENCE_MESSAGE);
        }
        return new Target(room.getId(), room.getPublicId(), partnerId);
    }

    private void requireReportableAccused(Long accusedUserId) {
        User accused = userRepository.findByIdAndDeletedAtIsNull(accusedUserId)
                .orElseThrow(() -> notFound("신고 대상을 찾을 수 없습니다."));
        if (accused.getStatus() != UserStatus.ACTIVE) {
            throw new BusinessException(ReportErrorCode.TARGET_ALREADY_SANCTIONED);
        }
    }

    private static BusinessException notFound(String message) {
        return new BusinessException(CommonErrorCode.RESOURCE_NOT_FOUND, message);
    }
}
