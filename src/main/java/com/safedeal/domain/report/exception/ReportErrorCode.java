package com.safedeal.domain.report.exception;

import com.safedeal.global.exception.ErrorCode;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

@Getter
@RequiredArgsConstructor
public enum ReportErrorCode implements ErrorCode {

    DUPLICATE_ACTIVE_REPORT(HttpStatus.CONFLICT, "RPT001",
            "이미 같은 사유로 접수된 신고가 있습니다."),

    REPORT_ALREADY_CLOSED(HttpStatus.CONFLICT, "RPT002",
            "처리가 끝난 신고는 같은 사유로 다시 접수할 수 없습니다."),

    DAILY_REPORT_LIMIT_EXCEEDED(HttpStatus.TOO_MANY_REQUESTS, "RPT003",
            "신고는 하루 10건까지 가능합니다."),

    REASON_NOT_ALLOWED_FOR_TARGET(HttpStatus.BAD_REQUEST, "RPT004",
            "이 대상에는 선택할 수 없는 신고 사유입니다."),

    INVALID_EVIDENCE_MESSAGE(HttpStatus.BAD_REQUEST, "RPT005",
            "증거 메시지가 올바르지 않습니다."),

    SELF_REPORT_NOT_ALLOWED(HttpStatus.BAD_REQUEST, "RPT006",
            "본인 매물은 신고할 수 없습니다."),

    TARGET_ALREADY_SANCTIONED(HttpStatus.CONFLICT, "RPT007",
            "이미 제재가 끝난 대상입니다.");

    private final HttpStatus status;
    private final String code;
    private final String message;
}
