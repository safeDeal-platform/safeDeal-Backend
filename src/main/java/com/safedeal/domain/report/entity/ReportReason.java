package com.safedeal.domain.report.entity;

import java.util.EnumSet;
import java.util.Set;

public enum ReportReason {

    FRAUD(EnumSet.of(ReportTargetType.LISTING)),
    PROHIBITED(EnumSet.of(ReportTargetType.LISTING)),
    SPAM(EnumSet.of(ReportTargetType.LISTING, ReportTargetType.CHAT)),
    ABUSE(EnumSet.of(ReportTargetType.CHAT)),
    IMPERSONATION(EnumSet.of(ReportTargetType.LISTING, ReportTargetType.CHAT)),
    ETC(EnumSet.of(ReportTargetType.LISTING, ReportTargetType.CHAT));

    private final Set<ReportTargetType> allowedTargets;

    ReportReason(Set<ReportTargetType> allowedTargets) {
        this.allowedTargets = allowedTargets;
    }

    public boolean allowsFor(ReportTargetType target) {
        return target != null && allowedTargets.contains(target);
    }
}
