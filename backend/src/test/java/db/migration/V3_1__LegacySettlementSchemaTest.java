package db.migration;

import org.junit.jupiter.api.Test;
import org.flywaydb.core.Flyway;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.UUID;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class V3_1__LegacySettlementSchemaTest {

    @Test
    void flywayDiscoversTheCompatibilityMigrationBeforeV4() {
        String name = "flyway_" + UUID.randomUUID().toString().replace("-", "");
        DriverManagerDataSource dataSource = new DriverManagerDataSource(
                "jdbc:h2:mem:" + name + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");

        var migrations = Arrays.stream(Flyway.configure()
                        .dataSource(dataSource)
                        .locations("classpath:db/migration")
                        .load()
                        .info()
                        .all())
                .filter(migration -> migration.getVersion() != null)
                .toList();
        var compatibility = migrations.stream()
                .filter(migration -> "3.1".equals(migration.getVersion().getVersion()))
                .findFirst()
                .orElseThrow();
        var versionFour = migrations.stream()
                .filter(migration -> "4".equals(migration.getVersion().getVersion()))
                .findFirst()
                .orElseThrow();

        assertTrue(compatibility.getVersion().compareTo(versionFour.getVersion()) < 0);
    }

    @Test
    void restoresMissingTablesForAnEmptyLegacySchema() throws Exception {
        try (Connection connection = createLegacySchema()) {
            V3_1__LegacySettlementSchema.migrateLegacySchema(connection);

            assertTrue(tableExists(connection, "customer"));
            assertTrue(tableExists(connection, "idempotency_record"));
        }
    }

    @Test
    void refusesToGuessCustomerBalancesWhenLegacyLedgerHasData() throws Exception {
        try (Connection connection = createLegacySchema()) {
            try (Statement statement = connection.createStatement()) {
                statement.executeUpdate("INSERT INTO balances (tenant_id, amount) VALUES ('tenant-a', 100)");
            }

            assertThrows(IllegalStateException.class,
                    () -> V3_1__LegacySettlementSchema.migrateLegacySchema(connection));
            assertFalse(tableExists(connection, "customer"));
        }
    }

    @Test
    void tablesInAnotherSchemaCannotHideMissingLegacySettlementTables() throws Exception {
        try (Connection connection = createLegacySchema()) {
            try (Statement statement = connection.createStatement()) {
                statement.execute("CREATE SCHEMA unrelated");
                statement.execute("CREATE TABLE unrelated.customer (id VARCHAR(64) PRIMARY KEY)");
                statement.execute("CREATE TABLE unrelated.idempotency_record (idempotency_key VARCHAR(128) PRIMARY KEY)");
                statement.executeUpdate("INSERT INTO balances (tenant_id, amount) VALUES ('tenant-a', 100)");
            }

            assertThrows(IllegalStateException.class,
                    () -> V3_1__LegacySettlementSchema.migrateLegacySchema(connection));
            assertFalse(tableExists(connection, "customer"));
            assertFalse(tableExists(connection, "idempotency_record"));
        }
    }

    private Connection createLegacySchema() throws Exception {
        String name = "legacy_" + UUID.randomUUID().toString().replace("-", "");
        Connection connection = DriverManager.getConnection(
                "jdbc:h2:mem:" + name + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "sa", "");
        try (Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE balances (tenant_id VARCHAR(64) PRIMARY KEY, amount NUMERIC(38, 2) NOT NULL DEFAULT 0, updated_at TIMESTAMP)");
            statement.execute("CREATE TABLE ledger_entries (id VARCHAR(64) PRIMARY KEY, tenant_id VARCHAR(64) NOT NULL, type VARCHAR(50) NOT NULL, amount NUMERIC(38, 2) NOT NULL, reference_id VARCHAR(64), created_at TIMESTAMP)");
            statement.execute("CREATE TABLE outbox_events (id VARCHAR(64) PRIMARY KEY, aggregate_type VARCHAR(100) NOT NULL, aggregate_id VARCHAR(64) NOT NULL, event_type VARCHAR(100) NOT NULL, payload TEXT NOT NULL, status VARCHAR(50) NOT NULL DEFAULT 'PENDING', created_at TIMESTAMP)");
        }
        return connection;
    }

    private boolean tableExists(Connection connection, String tableName) throws Exception {
        try (var tables = connection.getMetaData().getTables(
                connection.getCatalog(), connection.getSchema(), null, new String[] { "TABLE" })) {
            while (tables.next()) {
                if (tableName.equalsIgnoreCase(tables.getString("TABLE_NAME"))
                        && connection.getSchema().equals(tables.getString("TABLE_SCHEM"))) return true;
            }
        }
        return false;
    }
}
