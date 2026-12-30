package com.safedeal.domain.report.entity;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

public enum ReportStatus {

    RECEIVED,

    REVIEWING,

    RESOLVED,

    REJECTED,

    CANCELLED;

    private static final Map<ReportStatus, Set<ReportStatus>> ALLOWED =
            new EnumMap<>(ReportStatus.class);

    static {
        ALLOWED.put(RECEIVED, EnumSet.of(REVIEWING, CANCELLED));
        ALLOWED.put(REVIEWING, EnumSet.of(RESOLVED, REJECTED));
        ALLOWED.put(CANCELLED, EnumSet.of(RECEIVED));
        ALLOWED.put(RESOLVED, EnumSet.noneOf(ReportStatus.class));
        ALLOWED.put(REJECTED, EnumSet.noneOf(ReportStatus.class));
    }

    public boolean canTransitionTo(ReportStatus target) {
        return target != null && ALLOWED.get(this).contains(target);
    }
}
