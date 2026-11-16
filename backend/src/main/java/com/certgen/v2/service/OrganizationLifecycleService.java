package com.certgen.v2.service;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service
public class OrganizationLifecycleService {

    public static class OrganizationSuspendedException extends RuntimeException {
        public OrganizationSuspendedException(String message) {
            super(message);
        }
    }

    public static class OrganizationArchivedException extends RuntimeException {
        public OrganizationArchivedException(String message) {
            super(message);
        }
    }

    private final JdbcTemplate jdbcTemplate;

    public OrganizationLifecycleService(@Qualifier("superAdminJdbcTemplate") JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /**
     * Validates that the organization is ACTIVE.
     * Throws OrganizationSuspendedException (HTTP 403) if SUSPENDED.
     * Throws OrganizationArchivedException (HTTP 410) if ARCHIVED.
     */
    public void validateOrganizationActive(UUID organizationId) {
        if (organizationId == null) {
            return;
        }

        try {
            String status = jdbcTemplate.queryForObject(
                    "SELECT status FROM organizations WHERE id = ?",
                    String.class,
                    organizationId
            );

            if ("SUSPENDED".equalsIgnoreCase(status)) {
                throw new OrganizationSuspendedException("Organization " + organizationId + " is currently SUSPENDED. Operations are restricted.");
            }
            if ("ARCHIVED".equalsIgnoreCase(status)) {
                throw new OrganizationArchivedException("Organization " + organizationId + " has been ARCHIVED. Operations are permanently disabled.");
            }
        } catch (EmptyResultDataAccessException e) {
            throw new IllegalArgumentException("Organization not found: " + organizationId);
        }
    }
}
