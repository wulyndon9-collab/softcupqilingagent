package com.cup.opsagent.audit;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.Test;

import java.sql.DriverManager;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class AuditAnchorMigrationUpgradeTest {

    @Test
    void upgradingV6DatabaseBackfillsTheAnchorAndThenRemovesPartitionColumns() throws Exception {
        String url = "jdbc:h2:mem:audit-anchor-upgrade-" + UUID.randomUUID()
                + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH;DB_CLOSE_DELAY=-1";
        Flyway.configure()
                .dataSource(url, "sa", "")
                .locations("classpath:db/migration")
                .target(MigrationVersion.fromVersion("6"))
                .load()
                .migrate();

        try (var connection = DriverManager.getConnection(url, "sa", "")) {
            try (var trace = connection.prepareStatement("""
                    insert into audit_traces (
                        trace_id, user_input, started_at, status, final_answer, tenant_id, append_version
                    ) values (?, ?, ?, ?, ?, ?, ?)
                    """)) {
                trace.setString(1, "trace-upgrade");
                trace.setString(2, "redacted");
                trace.setObject(3, java.sql.Timestamp.from(Instant.parse("2026-07-14T00:00:00Z")));
                trace.setString(4, "RUNNING");
                trace.setString(5, "");
                trace.setString(6, "tenant-a");
                trace.setLong(7, 2);
                trace.executeUpdate();
            }
            for (int sequence = 1; sequence <= 2; sequence++) {
                try (var event = connection.prepareStatement("""
                        insert into audit_events (
                            trace_id, event_type, event_time, success, payload, error_message,
                            previous_hash, event_hash, tenant_id, sequence_no, schema_version, key_id
                        ) values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """)) {
                    event.setString(1, "trace-upgrade");
                    event.setString(2, "PLAN_GENERATED");
                    event.setObject(3, java.sql.Timestamp.from(
                            Instant.parse("2026-07-14T00:00:00Z").plusSeconds(sequence)));
                    event.setBoolean(4, true);
                    event.setString(5, "{}");
                    event.setString(6, "");
                    event.setString(7, sequence == 1 ? AuditHasher.GENESIS_HASH : "1".repeat(64));
                    event.setString(8, String.valueOf(sequence).repeat(64));
                    event.setString(9, "tenant-a");
                    event.setLong(10, sequence);
                    event.setInt(11, 2);
                    event.setString(12, "key-v1");
                    event.executeUpdate();
                }
            }
        }

        Flyway.configure()
                .dataSource(url, "sa", "")
                .locations("classpath:db/migration")
                .load()
                .migrate();

        try (var connection = DriverManager.getConnection(url, "sa", "");
             var statement = connection.prepareStatement("""
                     select trace_id, sequence_no, root_hash, published_sequence_no
                     from audit_anchor_outbox
                     """)) {
            try (var result = statement.executeQuery()) {
                assertThat(result.next()).isTrue();
                assertThat(result.getString("trace_id")).isEqualTo("trace-upgrade");
                assertThat(result.getLong("sequence_no")).isEqualTo(2);
                assertThat(result.getString("root_hash")).isEqualTo("2".repeat(64));
                assertThat(result.getLong("published_sequence_no")).isZero();
                assertThat(result.next()).isFalse();
            }
            assertLegacyPartitionColumnsWereRemoved(connection);
            assertThat(primaryKeyColumns(connection, "audit_anchor_outbox"))
                    .containsExactly("trace_id");
            assertThat(primaryKeyColumns(connection, "mcp_invocations"))
                    .containsExactly("idempotency_key");
        }
    }

    private void assertLegacyPartitionColumnsWereRemoved(java.sql.Connection connection) throws Exception {
        for (String table : List.of(
                "approval_records",
                "execution_leases",
                "execution_records",
                "audit_traces",
                "audit_events",
                "audit_anchor_outbox",
                "mcp_invocations"
        )) {
            try (var columns = connection.getMetaData().getColumns(null, null, table, "tenant_id")) {
                assertThat(columns.next())
                        .as("legacy partition column on %s", table)
                        .isFalse();
            }
        }
    }

    private List<String> primaryKeyColumns(java.sql.Connection connection, String table) throws Exception {
        List<String> columns = new ArrayList<>();
        try (var rows = connection.getMetaData().getPrimaryKeys(
                connection.getCatalog(), connection.getSchema(), table)) {
            while (rows.next()) {
                columns.add(rows.getString("COLUMN_NAME").toLowerCase(Locale.ROOT));
            }
        }
        return columns;
    }
}
