package com.safedeal.domain.report.repository;

import com.safedeal.domain.report.entity.Report;

public interface ReportLockingRepository {

    Report refreshForUpdate(Report report);
}
