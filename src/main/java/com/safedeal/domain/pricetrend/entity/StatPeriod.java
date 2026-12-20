package com.safedeal.domain.pricetrend.entity;

import java.util.Arrays;

public enum StatPeriod {

    D7("7d"),
    D30("30d");

    private final String code;

    StatPeriod(String code) {
        this.code = code;
    }

    public String getCode() {
        return code;
    }

    public static StatPeriod fromCode(String code) {
        return Arrays.stream(values())
                .filter(p -> p.code.equals(code))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("지원하지 않는 기간입니다: " + code));
    }
}
