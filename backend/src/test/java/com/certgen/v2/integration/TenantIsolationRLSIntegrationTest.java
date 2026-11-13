package com.certgen.v2.integration;

import com.certgen.v2.BaseIntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessException;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Test Suite 6: Database-Level Cross-Tenant RLS Boundary Breach Test")
public class TenantIsolationRLSIntegrationTest extends BaseIntegrationTest {

    @Test
    @DisplayName("Should mathematically enforce RLS via cryptographic HMAC and block raw cross-tenant SQL forgery")
    void testTenantIsolationAndHMACEnforcement() throws Exception {
        // Setup two distinct tenant organizations
        UUID orgVictim = createTestOrganization("Victim Org", "victim-" + UUID.randomUUID());
        UUID orgAttacker = createTestOrganization("Attacker Org", "attacker-" + UUID.randomUUID());

        UUID victimTemplateVersion = createTestTemplateVersion(orgVictim);
        UUID attackerTemplateVersion = createTestTemplateVersion(orgAttacker);

        // Insert victim certificate
        UUID victimCertId = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO certificates (id, organization_id, template_version_id, certificate_id, recipient_name, recipient_email, course_name, issue_date) " +
                        "VALUES (?, ?, ?, 'CERT-VICTIM-1', 'Victim User', 'victim@org.com', 'Top Secret Training', ?)",
                victimCertId, orgVictim, victimTemplateVersion, LocalDate.now()
        );

        // Insert attacker certificate
        UUID attackerCertId = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO certificates (id, organization_id, template_version_id, certificate_id, recipient_name, recipient_email, course_name, issue_date) " +
                        "VALUES (?, ?, ?, 'CERT-ATTACK-1', 'Attacker User', 'attacker@org.com', 'Basic Training', ?)",
                attackerCertId, orgAttacker, attackerTemplateVersion, LocalDate.now()
        );

        String jdbcUrl = postgres.getJdbcUrl();

        // 1. Direct connection as unprivileged app_tenant_user
        try (Connection conn = DriverManager.getConnection(jdbcUrl, "app_tenant_user", "tenant_password")) {
            conn.setAutoCommit(false); // In transaction

            try (Statement stmt = conn.createStatement()) {
                // A. Without any session context -> verify_tenant_context() returns NULL -> 0 rows returned
                ResultSet rsNoContext = stmt.executeQuery("SELECT COUNT(*) FROM certificates;");
                assertTrue(rsNoContext.next());
                assertEquals(0, rsNoContext.getInt(1), "Zero rows must be returned when no tenant context is set");

                // B. Attacker attempts to forge victim tenant ID with NO signature
                stmt.execute("SET LOCAL app.current_tenant_id = '" + orgVictim + "';");
                ResultSet rsForgedNoSig = stmt.executeQuery("SELECT COUNT(*) FROM certificates;");
                assertTrue(rsForgedNoSig.next());
                assertEquals(0, rsForgedNoSig.getInt(1), "Forged tenant ID without signature must return 0 rows");

                // C. Attacker attempts to forge with a fake/random signature
                stmt.execute("SET LOCAL app.tenant_signature = 'deadbeefcafebabe0123456789abcdefdeadbeefcafebabe0123456789abcdef';");
                ResultSet rsForgedBadSig = stmt.executeQuery("SELECT COUNT(*) FROM certificates;");
                assertTrue(rsForgedBadSig.next());
                assertEquals(0, rsForgedBadSig.getInt(1), "Forged signature must return 0 rows");

                // D. Attacker uses valid signature for Attacker Org, but tries to query Victim Org
                String attackerSig = tenantContextSigner.generateSignature(orgAttacker);
                stmt.execute("SET LOCAL app.current_tenant_id = '" + orgVictim + "';");
                stmt.execute("SET LOCAL app.tenant_signature = '" + attackerSig + "';"); // Mismatched sig for victim!
                ResultSet rsMismatchedSig = stmt.executeQuery("SELECT COUNT(*) FROM certificates;");
                assertTrue(rsMismatchedSig.next());
                assertEquals(0, rsMismatchedSig.getInt(1), "Cross-tenant signature mismatch must return 0 rows");

                // E. Legitimate session for Attacker Org: correctly signed
                stmt.execute("SET LOCAL app.current_tenant_id = '" + orgAttacker + "';");
                stmt.execute("SET LOCAL app.tenant_signature = '" + attackerSig + "';");
                ResultSet rsValid = stmt.executeQuery("SELECT certificate_id FROM certificates;");
                assertTrue(rsValid.next(), "Attacker should be able to view their own certificate");
                assertEquals("CERT-ATTACK-1", rsValid.getString("certificate_id"));
                assertFalse(rsValid.next(), "Attacker must NEVER see victim certificates");

                // F. Attacker attempts to breach internal_security schema to steal HMAC signing key
                Exception breachEx = assertThrows(Exception.class, () -> {
                    stmt.executeQuery("SELECT secret_key FROM internal_security.hmac_keys;");
                });
                assertTrue(
                        breachEx.getMessage().toLowerCase().contains("permission denied") ||
                        breachEx.getMessage().toLowerCase().contains("internal_security"),
                        "Tenant role must be forbidden from accessing internal_security schema"
                );
            }
        }

        // 2. Platform Super Admin Connection (app_superadmin_user)
        try (Connection superConn = DriverManager.getConnection(jdbcUrl, "app_superadmin_user", "superadmin_password")) {
            try (Statement superStmt = superConn.createStatement()) {
                // Super Admin bypasses RLS and can see all tenant records across the platform
                ResultSet rsSuper = superStmt.executeQuery("SELECT COUNT(*) FROM certificates;");
                assertTrue(rsSuper.next());
                assertTrue(rsSuper.getInt(1) >= 2, "Superadmin should have unrestricted platform-wide visibility");
            }
        }
    }
}

