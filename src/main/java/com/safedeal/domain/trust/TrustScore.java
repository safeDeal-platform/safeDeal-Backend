package com.safedeal.domain.trust;

import java.math.BigDecimal;

public final class TrustScore {

    public static final int MIN = 0;

    public static final int MAX = 1000;

    public static final int INITIAL = 500;

    public static final int PROTECTED_FLOOR = 300;

    private TrustScore() {
    }

    public static BigDecimal display(int internalScore) {
        return BigDecimal.valueOf(internalScore, 1);
    }

    public static int clamp(int rawScore, boolean floorReleased) {
        int floor = floorReleased ? MIN : PROTECTED_FLOOR;
        return Math.max(floor, Math.min(MAX, rawScore));
    }
}
