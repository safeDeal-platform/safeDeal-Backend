package com.safedeal.domain.report.dto;

import com.safedeal.domain.report.entity.ReportStatus;

import java.time.Instant;

public record ReportCreateResponse(String reportId, ReportStatus status, Instant receivedAt) {
}
