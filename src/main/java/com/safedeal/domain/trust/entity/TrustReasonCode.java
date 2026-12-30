package com.safedeal.domain.trust.entity;

public enum TrustReasonCode {

    TRADE_COMPLETED(+10),

    REPORT_CONFIRMED(-300),

    REVIEW_LIKE(+3),

    REVIEW_DISLIKE(-5);

    private final int delta;

    TrustReasonCode(int delta) {
        this.delta = delta;
    }

    public int delta() {
        return delta;
    }

    public boolean isAbuseCapped() {
        return this == TRADE_COMPLETED;
    }

    public boolean releasesFloor() {
        return this == REPORT_CONFIRMED;
    }
}
