package com.safedeal.domain.trust.service;

import com.safedeal.domain.trust.dto.TrustScoreChange;
import com.safedeal.domain.trust.entity.TrustReasonCode;
import com.safedeal.domain.trust.entity.TrustRefType;
import com.safedeal.global.event.EventEnvelope;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.kafka.annotation.KafkaListener;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class TrustEventConsumerTest {

    private static final String ENVELOPE_EVENT_ID = "envelope-1";

    private final TrustScoreService trustScoreService = mock(TrustScoreService.class);
    private final TrustEventConsumer consumer = new TrustEventConsumer(trustScoreService);

    @Test
    @DisplayName("거래완료 이벤트는 거래 상대를 담은 거래완료 변동으로 바뀐다")
    void tradeCompletedBecomesTradeChange() {
        consumer.onTradeEvent(envelope("trade.completed", 1, tradePayload()));

        verify(trustScoreService).apply(new TrustScoreChange(
                42L, TrustReasonCode.TRADE_COMPLETED, TrustRefType.ORDER_ITEM, 7L, 99L, "fact-1"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"FRAUD", "SPAM"})
    @DisplayName("제재 확정은 신고 사유와 상관없이 같은 감점 변동으로 바뀐다")
    void reportResolvedIgnoresReportReason(String reportReason) {
        consumer.onReportEvent(envelope("report.resolved", 1, Map.of(
                "userId", 42, "refId", 7, "eventId", "fact-1", "reasonCode", reportReason)));

        verify(trustScoreService).apply(new TrustScoreChange(
                42L, TrustReasonCode.REPORT_CONFIRMED, TrustRefType.REPORT, 7L, null, "fact-1"));
    }

    @Test
    @DisplayName("관심 없는 종류의 이벤트는 버전이 달라도 조용히 넘긴다")
    void unrelatedEventTypeIsIgnored() {
        consumer.onTradeEvent(envelope("trade.shipped", 2, tradePayload()));
        consumer.onReportEvent(envelope("report.created", 2, tradePayload()));

        verifyNoInteractions(trustScoreService);
    }

    @Test
    @DisplayName("아는 종류인데 버전이 다르면 넘기지 않고 예외를 던진다")
    void unsupportedVersionIsRejected() {
        assertThatThrownBy(() -> consumer.onTradeEvent(envelope("trade.completed", 2, tradePayload())))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> consumer.onReportEvent(envelope("report.resolved", 2, tradePayload())))
                .isInstanceOf(IllegalStateException.class);

        verifyNoInteractions(trustScoreService);
    }

    @ParameterizedTest
    @CsvSource(value = {"fact-1, fact-1", "'  ', envelope-1", "NULL, envelope-1"}, nullValues = "NULL")
    @DisplayName("중복을 거르는 키는 본문의 eventId를 먼저 쓰고, 없거나 비면 봉투의 eventId를 쓴다")
    void idempotencyKeyPrefersPayload(String payloadEventId, String expected) {
        Map<String, Object> payload = tradePayload();
        payload.put("eventId", payloadEventId);

        consumer.onTradeEvent(envelope("trade.completed", 1, payload));

        verify(trustScoreService).apply(new TrustScoreChange(
                42L, TrustReasonCode.TRADE_COMPLETED, TrustRefType.ORDER_ITEM, 7L, 99L, expected));
    }

    @Test
    @DisplayName("번호는 Integer·Long·문자열 어느 형태로 와도 같은 값으로 읽는다")
    void idsAreReadFromAnyNumberForm() {
        Map<String, Object> payload = tradePayload();
        payload.put("userId", 42);
        payload.put("refId", 7L);
        payload.put("counterpartyId", " 99 ");

        consumer.onTradeEvent(envelope("trade.completed", 1, payload));

        verify(trustScoreService).apply(new TrustScoreChange(
                42L, TrustReasonCode.TRADE_COMPLETED, TrustRefType.ORDER_ITEM, 7L, 99L, "fact-1"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"userId", "refId", "counterpartyId"})
    @DisplayName("거래완료의 필수 번호가 없거나 숫자가 아니면 어느 필드인지 알리며 거부한다")
    void missingOrMalformedIdIsRejected(String field) {
        Map<String, Object> missing = tradePayload();
        missing.remove(field);
        Map<String, Object> malformed = tradePayload();
        malformed.put(field, "abc");

        assertThatThrownBy(() -> consumer.onTradeEvent(envelope("trade.completed", 1, missing)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("field=" + field);
        assertThatThrownBy(() -> consumer.onTradeEvent(envelope("trade.completed", 1, malformed)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("field=" + field);

        verifyNoInteractions(trustScoreService);
    }

    @Test
    @DisplayName("본문이 없는 이벤트는 거부한다")
    void emptyPayloadIsRejected() {
        assertThatThrownBy(() -> consumer.onTradeEvent(envelope("trade.completed", 1, null)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("점수 반영이 실패하면 예외를 삼키지 않고 그대로 올려 재시도되게 한다")
    void failureIsPropagated() {
        IllegalStateException failure = new IllegalStateException("DB 연결 실패");
        doThrow(failure).when(trustScoreService).apply(any());

        assertThatThrownBy(() -> consumer.onTradeEvent(envelope("trade.completed", 1, tradePayload())))
                .isSameAs(failure);
    }

    @ParameterizedTest
    @CsvSource({
            "onTradeEvent, ${app.kafka.topics.trade-events}",
            "onReportEvent, ${app.kafka.topics.report-events}"})
    @DisplayName("서버가 여러 대여도 한 대만 처리하도록 수신 그룹을 고정한다")
    void consumerGroupIsFixed(String method, String topic) throws NoSuchMethodException {
        KafkaListener listener = TrustEventConsumer.class
                .getMethod(method, EventEnvelope.class).getAnnotation(KafkaListener.class);

        assertThat(listener.groupId()).isEqualTo("safedeal-trust-v1");
        assertThat(listener.topics()).containsExactly(topic);
    }

    private static Map<String, Object> tradePayload() {
        return new HashMap<>(Map.of("userId", 42, "refId", 7, "counterpartyId", 99, "eventId", "fact-1"));
    }

    private static EventEnvelope<Map<String, Object>> envelope(
            String eventType, int version, Map<String, Object> payload) {
        return new EventEnvelope<>(ENVELOPE_EVENT_ID, eventType, version, "TEST", "1",
                Instant.parse("2026-12-25T00:00:00Z"), "test", "correlation-1", payload);
    }
}
