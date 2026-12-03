package db.migration;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

/** Restores the V2 settlement tables before V4 for empty legacy schemas missing them. */
public class V3_1__LegacySettlementSchema extends BaseJavaMigration {

    @Override
    public void migrate(Context context) throws Exception {
        migrateLegacySchema(context.getConnection());
    }

    static void migrateLegacySchema(Connection connection) throws SQLException {
        boolean customerMissing = !tableExists(connection, "customer");
        boolean idempotencyMissing = !tableExists(connection, "idempotency_record");

        if ((customerMissing || idempotencyMissing)
                && (hasRows(connection, "balances")
                || hasRows(connection, "ledger_entries")
                || hasRows(connection, "outbox_events"))) {
            throw new IllegalStateException(
                    "Legacy settlement tables are missing while balances, ledger, or outbox contain data. "
                            + "Back up and reconcile customer balances before upgrading this database.");
        }

        try (Statement statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS customer (
                        id VARCHAR(64) PRIMARY KEY,
                        tenant_id VARCHAR(64) NOT NULL,
                        balance NUMERIC(38, 0) NOT NULL DEFAULT 0,
                        chain_seq BIGINT NOT NULL DEFAULT -1,
                        created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
                    )
                    """);
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS idempotency_record (
                        idempotency_key VARCHAR(128) PRIMARY KEY,
                        request_hash VARCHAR(64) NOT NULL,
                        response_body TEXT NOT NULL,
                        status_code INT NOT NULL,
                        created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
                    )
                    """);
        }
    }

    private static boolean tableExists(Connection connection, String tableName) throws SQLException {
        String schema = connection.getSchema();
        if (schema == null || schema.isBlank()) {
            throw new SQLException("Cannot determine the current schema for legacy settlement table checks");
        }
        try (ResultSet tables = connection.getMetaData().getTables(
                connection.getCatalog(), schema, tableName, new String[] { "TABLE" })) {
            while (tables.next()) {
                if (tableName.equalsIgnoreCase(tables.getString("TABLE_NAME"))
                        && schema.equals(tables.getString("TABLE_SCHEM"))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasRows(Connection connection, String tableName) throws SQLException {
        try (Statement statement = connection.createStatement();
                ResultSet rows = statement.executeQuery("SELECT EXISTS (SELECT 1 FROM " + tableName + ")")) {
            return rows.next() && rows.getBoolean(1);
        }
    }
}
