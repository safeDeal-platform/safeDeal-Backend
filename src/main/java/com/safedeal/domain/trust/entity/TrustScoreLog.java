package com.safedeal.domain.trust.entity;

import com.safedeal.global.entity.CreatedEntity;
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

@Entity
@Table(
        name = "trust_score_logs",
        uniqueConstraints = {
                @UniqueConstraint(name = "uk_trust_log_event", columnNames = "event_id"),
                @UniqueConstraint(
                        name = "uk_trust_log_fact",
                        columnNames = {"user_id", "reason_code", "ref_type", "ref_id"})
        },
        indexes = @Index(
                name = "idx_trust_log_abuse",
                columnList = "user_id, counterparty_id, reason_code, created_at")
)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class TrustScoreLog extends CreatedEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "reason_code", nullable = false, length = 30, updatable = false)
    private TrustReasonCode reasonCode;

    @Enumerated(EnumType.STRING)
    @Column(name = "ref_type", nullable = false, length = 20, updatable = false)
    private TrustRefType refType;

    @Column(name = "ref_id", nullable = false, updatable = false)
    private Long refId;

    @Column(nullable = false, updatable = false)
    private int delta;

    @Column(name = "score_after", nullable = false, updatable = false)
    private int scoreAfter;

    @Column(name = "counterparty_id", updatable = false)
    private Long counterpartyId;

    @Column(name = "event_id", nullable = false, length = 100, updatable = false)
    private String eventId;

    private TrustScoreLog(Long userId, TrustReasonCode reasonCode, TrustRefType refType, Long refId,
                          int delta, int scoreAfter, Long counterpartyId, String eventId) {
        this.userId = userId;
        this.reasonCode = reasonCode;
        this.refType = refType;
        this.refId = refId;
        this.delta = delta;
        this.scoreAfter = scoreAfter;
        this.counterpartyId = counterpartyId;
        this.eventId = eventId;
    }

    public static TrustScoreLog record(Long userId, TrustReasonCode reasonCode, TrustRefType refType,
                                       Long refId, int delta, int scoreAfter, Long counterpartyId,
                                       String eventId) {
        return new TrustScoreLog(userId, reasonCode, refType, refId, delta, scoreAfter,
                counterpartyId, eventId);
    }
}
