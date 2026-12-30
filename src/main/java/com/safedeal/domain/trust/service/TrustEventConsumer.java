package com.safedeal.domain.trust.service;

import com.safedeal.domain.trust.dto.TrustScoreChange;
import com.safedeal.domain.trust.entity.TrustReasonCode;
import com.safedeal.domain.trust.entity.TrustRefType;
import com.safedeal.global.event.EventEnvelope;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.util.Map;

@Slf4j
@Component
@RequiredArgsConstructor
public class TrustEventConsumer {

    private static final String GROUP = "safedeal-trust-v1";

    private static final String TRADE_COMPLETED = "trade.completed";

    private static final String REPORT_RESOLVED = "report.resolved";

    private static final int SUPPORTED_VERSION = 1;

    private final TrustScoreService trustScoreService;

    @KafkaListener(topics = "${app.kafka.topics.trade-events}", groupId = GROUP)
    public void onTradeEvent(EventEnvelope<Map<String, Object>> envelope) {
        if (!accepts(envelope, TRADE_COMPLETED)) {
            return;
        }
        trustScoreService.apply(new TrustScoreChange(
                requiredLong(envelope, "userId"),
                TrustReasonCode.TRADE_COMPLETED,
                TrustRefType.ORDER_ITEM,
                requiredLong(envelope, "refId"),
                requiredLong(envelope, "counterpartyId"),
                idempotencyKey(envelope)));
    }

    @KafkaListener(topics = "${app.kafka.topics.report-events}", groupId = GROUP)
    public void onReportEvent(EventEnvelope<Map<String, Object>> envelope) {
        if (!accepts(envelope, REPORT_RESOLVED)) {
            return;
        }
        trustScoreService.apply(new TrustScoreChange(
                requiredLong(envelope, "userId"),
                TrustReasonCode.REPORT_CONFIRMED,
                TrustRefType.REPORT,
                requiredLong(envelope, "refId"),
                null,
                idempotencyKey(envelope)));
    }

    private boolean accepts(EventEnvelope<Map<String, Object>> envelope, String eventType) {
        if (!eventType.equals(envelope.eventType())) {
            return false;
        }
        if (envelope.eventVersion() != SUPPORTED_VERSION) {
            throw new IllegalStateException("지원하지 않는 이벤트 버전입니다 - type=" + eventType
                    + " version=" + envelope.eventVersion() + " (지원: " + SUPPORTED_VERSION + ")");
        }
        return true;
    }

    private String idempotencyKey(EventEnvelope<Map<String, Object>> envelope) {
        Object fromPayload = payload(envelope).get("eventId");
        if (fromPayload != null && !fromPayload.toString().isBlank()) {
            return fromPayload.toString();
        }
        return envelope.eventId();
    }

    private Map<String, Object> payload(EventEnvelope<Map<String, Object>> envelope) {
        Map<String, Object> payload = envelope.payload();
        if (payload == null) {
            throw new IllegalArgumentException("payload가 비어 있습니다 - eventId=" + envelope.eventId());
        }
        return payload;
    }

    private Long requiredLong(EventEnvelope<Map<String, Object>> envelope, String field) {
        Object value = payload(envelope).get(field);
        if (value == null) {
            throw new IllegalArgumentException(
                    "필수 필드가 없습니다 - field=" + field + " eventId=" + envelope.eventId());
        }
        if (value instanceof Number number) {
            return number.longValue();
        }
        try {
            return Long.parseLong(value.toString().trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(
                    "숫자가 아닙니다 - field=" + field + " eventId=" + envelope.eventId(), e);
        }
    }
}
