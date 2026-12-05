package db.migration;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Runs only against the explicitly configured disposable PostgreSQL database. */
@EnabledIfEnvironmentVariable(named = "OCTAPOINT_TEST_POSTGRES_URL", matches = ".+")
class PostgresMigrationIntegrationTest {

    private final List<String> ownedSchemas = new ArrayList<>();
    private Connection connection;
    private String schema;
    private String url;
    private String user;
    private String password;

    @BeforeEach
    void createIsolatedSchema() throws SQLException {
        url = System.getenv("OCTAPOINT_TEST_POSTGRES_URL");
        user = System.getenv("OCTAPOINT_TEST_POSTGRES_USER");
        password = System.getenv("OCTAPOINT_TEST_POSTGRES_PASSWORD");
        assertNotNull(user, "OCTAPOINT_TEST_POSTGRES_USER must accompany the PostgreSQL test URL");
        assertNotNull(password, "OCTAPOINT_TEST_POSTGRES_PASSWORD must accompany the PostgreSQL test URL");
        connection = DriverManager.getConnection(url, user, password);
        assertEquals("PostgreSQL", connection.getMetaData().getDatabaseProductName());
        schema = createOwnedSchema();
        connection.setSchema(schema);
    }

    @AfterEach
    void dropOnlyOwnedSchemas() throws SQLException {
        if (connection == null) {
            return;
        }
        try (Connection currentConnection = connection;
                Statement statement = currentConnection.createStatement()) {
            for (int index = ownedSchemas.size() - 1; index >= 0; index--) {
                statement.execute("DROP SCHEMA IF EXISTS " + quotedOwnedSchema(ownedSchemas.get(index)) + " CASCADE");
            }
        }
    }

    @Test
    void freshDatabaseMigratesThroughV7AndRejectsLedgerUpdatesAndDeletes() throws SQLException {
        Flyway flyway = flyway("7");
        flyway.migrate();

        assertEquals(List.of("1", "2", "3", "3.1", "4", "5", "6", "7"),
                Arrays.stream(flyway.info().applied())
                        .filter(migration -> migration.getVersion() != null)
                        .map(migration -> migration.getVersion().getVersion())
                        .toList());
        assertV7Schema(flyway);
        insertTenant();
        execute("INSERT INTO ledger_entries (id, tenant_id, type, amount, customer_id, amount_vnd, chain_seq) "
                + "VALUES ('ledger-a', 'tenant-a', 'ISSUE', 25, 'customer-a', 25000, 0)");

        SQLException update = assertThrows(SQLException.class,
                () -> execute("UPDATE ledger_entries SET amount = 99 WHERE id = 'ledger-a'"));
        SQLException delete = assertThrows(SQLException.class,
                () -> execute("DELETE FROM ledger_entries WHERE id = 'ledger-a'"));
        assertEquals("P0001", update.getSQLState());
        assertEquals("P0001", delete.getSQLState());
        assertTrue(update.getMessage().contains("strictly prohibited"));
        assertTrue(delete.getMessage().contains("strictly prohibited"));
        try (Statement statement = connection.createStatement();
                ResultSet rows = statement.executeQuery("SELECT amount FROM ledger_entries WHERE id = 'ledger-a'")) {
            assertTrue(rows.next());
            assertEquals(0, new BigDecimal("25.00").compareTo(rows.getBigDecimal("amount")));
            assertFalse(rows.next());
        }
    }

    @Test
    void emptyLegacyV3SchemaRestoresSettlementTablesBeforeContinuingToV7() throws SQLException {
        prepareLegacySchema();

        Flyway compatibility = flyway("3.1");
        compatibility.migrate();
        assertEquals("3.1", compatibility.info().current().getVersion().getVersion());
        assertTrue(tableExists("customer"));
        assertTrue(tableExists("idempotency_record"));
        assertEquals(0, rowCount("customer"));
        assertEquals(0, rowCount("idempotency_record"));
        assertEquals(0, rowCount("balances"));
        assertEquals(0, rowCount("ledger_entries"));
        assertEquals(0, rowCount("outbox_events"));

        Flyway latest = flyway("7");
        latest.migrate();
        assertV7Schema(latest);
        insertTenant();
        execute("INSERT INTO customer (id, tenant_id, external_customer_id, sui_account_id) "
                + "VALUES ('tenant-a:customer-a', 'tenant-a', 'customer-a', '0x_test_account')");
        execute("INSERT INTO idempotency_record "
                + "(idempotency_key, request_hash, response_body, status_code, tenant_id) "
                + "VALUES ('tenant-a:test-key', 'test-hash', '{}', 200, 'tenant-a')");
        try (Statement statement = connection.createStatement();
                ResultSet rows = statement.executeQuery("SELECT balance, chain_seq, lifetime_earned_points FROM customer")) {
            assertTrue(rows.next());
            assertEquals(0, rows.getLong("balance"));
            assertEquals(-1, rows.getLong("chain_seq"));
            assertEquals(0, rows.getLong("lifetime_earned_points"));
            assertFalse(rows.next());
        }
        assertEquals(1, rowCount("idempotency_record"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"balances", "ledger_entries", "outbox_events"})
    void legacyBusinessRowsRequireReconciliationBeforeTablesCanBeInvented(String businessTable) throws SQLException {
        prepareLegacySchema();
        insertBusinessRow(businessTable);

        assertUnsafeLegacyUpgradeRefused(businessTable);
    }

    @Test
    void tablesInAnotherSchemaDoNotBypassLegacyReconciliation() throws SQLException {
        prepareLegacySchema();
        insertBusinessRow("balances");
        String unrelatedSchema = quotedOwnedSchema(createOwnedSchema());
        execute("CREATE TABLE " + unrelatedSchema + ".customer (id VARCHAR(64) PRIMARY KEY)");
        execute("CREATE TABLE " + unrelatedSchema + ".idempotency_record (idempotency_key VARCHAR(128) PRIMARY KEY)");

        assertUnsafeLegacyUpgradeRefused("balances");
    }

    private Flyway flyway(String target) {
        return Flyway.configure()
                .dataSource(url, user, password)
                .locations("classpath:db/migration")
                .schemas(schema)
                .defaultSchema(schema)
                .createSchemas(false)
                .target(target)
                .load();
    }

    private void prepareLegacySchema() throws SQLException {
        Flyway legacy = flyway("3");
        legacy.migrate();
        assertEquals("3", legacy.info().current().getVersion().getVersion());
        execute("DROP TABLE customer");
        execute("DROP TABLE idempotency_record");
        assertFalse(tableExists("customer"));
        assertFalse(tableExists("idempotency_record"));
    }

    private void assertUnsafeLegacyUpgradeRefused(String businessTable) throws SQLException {
        Flyway latest = flyway("7");
        FlywayException failure = assertThrows(FlywayException.class, latest::migrate);
        Throwable rootCause = failure;
        while (rootCause.getCause() != null) {
            rootCause = rootCause.getCause();
        }
        assertInstanceOf(IllegalStateException.class, rootCause);
        assertTrue(rootCause.getMessage().contains("Back up and reconcile customer balances"));
        assertEquals("3", latest.info().current().getVersion().getVersion());
        assertFalse(tableExists("customer"));
        assertFalse(tableExists("idempotency_record"));
        assertEquals(1, rowCount(businessTable));
    }

    private void assertV7Schema(Flyway flyway) throws SQLException {
        assertEquals("7", flyway.info().current().getVersion().getVersion());
        for (String table : List.of("tenants", "api_keys", "balances", "ledger_entries", "outbox_events",
                "customer", "idempotency_record", "app_users", "tenant_rules", "audit_logs", "webhook_deliveries",
                "reconciliation_reports", "anomaly_alerts", "ledger_anchors")) {
            assertTrue(tableExists(table), "Missing table in the test schema: " + table);
        }
        assertColumnType("customer", "balance", "bigint");
        assertColumnType("customer", "external_customer_id", "character varying");
        assertColumnType("customer", "lifetime_earned_points", "bigint");
        assertColumnType("customer", "sui_account_id", "character varying");
        assertColumnType("idempotency_record", "tenant_id", "character varying");
        assertColumnType("outbox_events", "order_key", "bigint");
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT indexname FROM pg_indexes WHERE schemaname = ?")) {
            statement.setString(1, schema);
            List<String> indexes = new ArrayList<>();
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    indexes.add(rows.getString("indexname"));
                }
            }
            assertTrue(indexes.containsAll(List.of("idx_ledger_tenant_cust_created", "idx_outbox_aggregate_id",
                    "idx_outbox_tenant_cust_status", "idx_customer_sui_account")));
        }
    }

    @Test
    void freshDatabaseMigratesThroughV13LatestSchema() throws SQLException {
        Flyway latest = Flyway.configure()
                .dataSource(url, user, password)
                .schemas(schema)
                .locations("classpath:db/migration")
                .load();
        latest.migrate();

        List<String> versions = Arrays.stream(latest.info().applied())
                .filter(m -> m.getVersion() != null)
                .map(m -> m.getVersion().getVersion())
                .toList();
        assertTrue(versions.containsAll(List.of("11", "12", "13")),
                "Expected V11-V13 migrations applied, got " + versions);

        for (String table : List.of(
                "tenant_rule_versions",
                "held_transactions",
                "tenant_modules",
                "tenant_role_permissions",
                "user_identity_links",
                "oidc_auth_states",
                "audit_evidence_bundles",
                "offline_balance_snapshots",
                "offline_sync_batches",
                "offline_sync_results")) {
            assertTrue(tableExists(table), "Expected table to exist after V13 migration: " + table);
        }
    }

    private void insertTenant() throws SQLException {
        execute("INSERT INTO tenants (id, name) VALUES ('tenant-a', 'Migration test tenant')");
    }

    private void insertBusinessRow(String table) throws SQLException {
        insertTenant();
        switch (table) {
            case "balances" -> execute("INSERT INTO balances (tenant_id, amount) VALUES ('tenant-a', 123)");
            case "ledger_entries" -> execute("INSERT INTO ledger_entries (id, tenant_id, type, amount) "
                    + "VALUES ('legacy-ledger', 'tenant-a', 'ISSUE', 123)");
            case "outbox_events" -> execute("INSERT INTO outbox_events "
                    + "(id, aggregate_type, aggregate_id, event_type, payload) "
                    + "VALUES ('legacy-event', 'CUSTOMER', 'legacy-customer', 'ISSUE', '{}')");
            default -> throw new IllegalArgumentException("Unsupported business fixture table");
        }
    }

    private boolean tableExists(String table) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT EXISTS (SELECT 1 FROM information_schema.tables WHERE table_schema = ? AND table_name = ?)")) {
            statement.setString(1, schema);
            statement.setString(2, table);
            try (ResultSet rows = statement.executeQuery()) {
                assertTrue(rows.next());
                return rows.getBoolean(1);
            }
        }
    }

    private void assertColumnType(String table, String column, String expectedType) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT data_type FROM information_schema.columns WHERE table_schema = ? AND table_name = ? AND column_name = ?")) {
            statement.setString(1, schema);
            statement.setString(2, table);
            statement.setString(3, column);
            try (ResultSet rows = statement.executeQuery()) {
                assertTrue(rows.next(), "Missing column: " + table + "." + column);
                assertEquals(expectedType, rows.getString("data_type"));
                assertFalse(rows.next());
            }
        }
    }

    private int rowCount(String table) throws SQLException {
        if (!List.of("balances", "ledger_entries", "outbox_events", "customer", "idempotency_record").contains(table)) {
            throw new IllegalArgumentException("Unsupported fixture table");
        }
        try (Statement statement = connection.createStatement();
                ResultSet rows = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
            assertTrue(rows.next());
            return rows.getInt(1);
        }
    }

    private void execute(String sql) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.executeUpdate(sql);
        }
    }

    private String createOwnedSchema() throws SQLException {
        String name = "octapoint_it_" + UUID.randomUUID().toString().replace("-", "");
        execute("CREATE SCHEMA " + quotedOwnedSchema(name));
        ownedSchemas.add(name);
        return name;
    }

    private String quotedOwnedSchema(String name) {
        if (!name.matches("octapoint_it_[0-9a-f]{32}")) {
            throw new IllegalArgumentException("Only generated integration-test schemas may be managed");
        }
        return "\"" + name + "\"";
    }
}
