package com.safedeal.domain.report.dto;

import com.safedeal.domain.report.entity.ReportReason;
import com.safedeal.domain.report.entity.ReportTargetType;
import com.safedeal.global.util.PublicIdGenerator;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record ReportCreateRequest(

        @NotNull(message = "신고 대상 종류는 필수입니다")
        ReportTargetType targetType,

        @NotBlank(message = "신고 대상 식별자는 필수입니다")
        @Size(min = PublicIdGenerator.LENGTH, max = PublicIdGenerator.LENGTH,
                message = "올바른 신고 대상 식별자가 아닙니다")
        String targetId,

        @NotNull(message = "신고 사유는 필수입니다")
        ReportReason reasonCode,

        @Size(max = 1000, message = "신고 상세 내용은 1,000자 이하여야 합니다")
        String detail,

        Long evidenceMessageId
) {
}
