package db.migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Removes the former SaaS partition key while preserving all security workflow data.
 *
 * <p>The previous composite primary keys were unnamed in SQL, so their generated names differ
 * between PostgreSQL and H2. Resolve those names through JDBC metadata instead of relying on
 * vendor-specific {@code DROP COLUMN ... CASCADE} syntax.</p>
 */
public final class V9__single_instance_security_domain extends BaseJavaMigration {

    @Override
    public void migrate(Context context) throws Exception {
        Connection connection = context.getConnection();

        dropIndex(connection, "idx_approval_records_tenant_status_created");
        dropIndex(connection, "idx_execution_leases_tenant_approval");
        dropIndex(connection, "idx_execution_records_tenant_status_created");
        dropIndex(connection, "idx_audit_traces_tenant_started");
        dropIndex(connection, "idx_audit_events_tenant_trace_sequence");
        dropIndex(connection, "idx_mcp_invocations_actor_updated");
        dropIndex(connection, "idx_mcp_invocations_execution");
        dropIndex(connection, "idx_mcp_invocations_trace");

        dropConstraint(connection, "approval_records", "chk_approval_tenant_id");
        dropConstraint(connection, "execution_leases", "chk_lease_tenant_id");
        dropConstraint(connection, "execution_records", "chk_execution_tenant_id");
        dropConstraint(connection, "execution_records", "uq_execution_records_tenant_idempotency");
        dropCompositePrimaryKey(connection, "audit_anchor_outbox", "tenant_id");
        dropCompositePrimaryKey(connection, "mcp_invocations", "tenant_id");

        dropColumn(connection, "approval_records", "tenant_id");
        dropColumn(connection, "execution_leases", "tenant_id");
        dropColumn(connection, "execution_records", "tenant_id");
        execute(connection, "alter table execution_records add constraint "
                + "uq_execution_records_idempotency_key unique (idempotency_key)");

        dropColumn(connection, "audit_traces", "tenant_id");
        dropColumn(connection, "audit_events", "tenant_id");

        dropColumn(connection, "audit_anchor_outbox", "tenant_id");
        execute(connection, "alter table audit_anchor_outbox add constraint "
                + "pk_audit_anchor_outbox primary key (trace_id)");

        dropColumn(connection, "mcp_invocations", "tenant_id");
        execute(connection, "alter table mcp_invocations add constraint "
                + "pk_mcp_invocations primary key (idempotency_key)");
        execute(connection, "create index idx_mcp_invocations_actor_updated "
                + "on mcp_invocations (actor_id, updated_at desc)");
        execute(connection, "create index idx_mcp_invocations_execution "
                + "on mcp_invocations (execution_id)");
        execute(connection, "create index idx_mcp_invocations_trace "
                + "on mcp_invocations (trace_id, updated_at desc)");
    }

    private void dropCompositePrimaryKey(Connection connection, String table, String requiredColumn)
            throws SQLException {
        Map<String, List<String>> primaryKeys = primaryKeys(connection, table);
        for (Map.Entry<String, List<String>> entry : primaryKeys.entrySet()) {
            if (entry.getValue().stream().map(value -> value.toLowerCase(Locale.ROOT))
                    .anyMatch(requiredColumn::equals)) {
                execute(connection, "alter table " + safe(table) + " drop constraint " + quoted(entry.getKey()));
            }
        }
    }

    private Map<String, List<String>> primaryKeys(Connection connection, String table) throws SQLException {
        DatabaseMetaData metadata = connection.getMetaData();
        Map<String, List<String>> result = readPrimaryKeys(metadata, connection, table);
        if (result.isEmpty()) {
            result = readPrimaryKeys(metadata, connection, table.toUpperCase(Locale.ROOT));
        }
        return result;
    }

    private Map<String, List<String>> readPrimaryKeys(
            DatabaseMetaData metadata,
            Connection connection,
            String table
    ) throws SQLException {
        Map<String, List<String>> result = new LinkedHashMap<>();
        try (ResultSet rows = metadata.getPrimaryKeys(connection.getCatalog(), connection.getSchema(), table)) {
            while (rows.next()) {
                String name = rows.getString("PK_NAME");
                String column = rows.getString("COLUMN_NAME");
                if (name == null || name.isBlank()) {
                    throw new SQLException("database did not expose the primary-key name for " + table);
                }
                result.computeIfAbsent(name, ignored -> new ArrayList<>()).add(column);
            }
        }
        return result;
    }

    private void dropIndex(Connection connection, String index) throws SQLException {
        execute(connection, "drop index if exists " + safe(index));
    }

    private void dropConstraint(Connection connection, String table, String constraint) throws SQLException {
        execute(connection, "alter table " + safe(table) + " drop constraint if exists " + safe(constraint));
    }

    private void dropColumn(Connection connection, String table, String column) throws SQLException {
        execute(connection, "alter table " + safe(table) + " drop column " + safe(column));
    }

    private void execute(Connection connection, String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    private String safe(String identifier) {
        if (identifier == null || !identifier.matches("[A-Za-z0-9_]+")) {
            throw new IllegalArgumentException("unsafe database identifier");
        }
        return identifier;
    }

    private String quoted(String identifier) {
        return "\"" + safe(identifier) + "\"";
    }
}
