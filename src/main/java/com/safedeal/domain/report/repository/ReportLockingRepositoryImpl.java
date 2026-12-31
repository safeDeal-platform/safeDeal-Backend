package com.safedeal.domain.report.repository;

import com.safedeal.domain.report.entity.Report;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;

public class ReportLockingRepositoryImpl implements ReportLockingRepository {

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    public Report refreshForUpdate(Report report) {
        entityManager.refresh(report, LockModeType.PESSIMISTIC_WRITE);
        return report;
    }
}
