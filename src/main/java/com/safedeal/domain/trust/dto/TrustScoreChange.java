package com.safedeal.domain.trust.dto;

import com.safedeal.domain.trust.entity.TrustReasonCode;
import com.safedeal.domain.trust.entity.TrustRefType;

public record TrustScoreChange(
        Long userId,
        TrustReasonCode reasonCode,
        TrustRefType refType,
        Long refId,
        Long counterpartyId,
        String eventId
) {
}
