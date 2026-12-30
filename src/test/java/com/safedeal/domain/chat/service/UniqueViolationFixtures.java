package com.safedeal.domain.chat.service;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;

import java.sql.SQLIntegrityConstraintViolationException;

final class UniqueViolationFixtures {

    private UniqueViolationFixtures() {
    }

    static DataIntegrityViolationException violationOf(String table, String constraintName) {
        String qualified = table + "." + constraintName;
        SQLIntegrityConstraintViolationException driver = new SQLIntegrityConstraintViolationException(
                "Duplicate entry '10-c-uuid-1' for key '" + qualified + "'");
        return new DataIntegrityViolationException(
                "could not execute statement",
                new ConstraintViolationException("could not execute statement", driver, "insert ...", qualified));
    }
}
