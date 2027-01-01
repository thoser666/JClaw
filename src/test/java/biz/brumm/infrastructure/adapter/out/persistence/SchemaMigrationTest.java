package biz.brumm.infrastructure.adapter.out.persistence;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationState;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Prüft den Migrationspfad der H2-Datenbank: eine vorhandene {@code jclaw.mv.db} aus der Zeit
 * vor Flyway wird auf Version 1 baselined (Daten bleiben, kein erneutes Anlegen), eine leere
 * Datenbank bekommt das komplette Schema, und spätere Migrationen (V3+) laufen auf beiden.
 */
class SchemaMigrationTest {

    private static final String MIGRATION_LOCATION = "classpath:db/migration";

    @Test
    void existingDatabaseIsBaselinedAndKeepsItsData(@TempDir Path dir) throws Exception {
        String url = url(dir);
        createLegacySchema(url);
        insertLegacySession(url, "s-alt", "Alte Sitzung");

        MigrateResult result = flyway(url).migrate();

        // V1 wird nicht erneut ausgeführt (nur Baseline), danach laufen V2 bis V9.
        assertThat(result.migrationsExecuted).isEqualTo(8);
        MigrationInfo current = flyway(url).info().current();
        assertThat(current).isNotNull();
        assertThat(current.getVersion().getVersion()).isEqualTo("9");
        assertThat(current.getState()).isEqualTo(MigrationState.SUCCESS);

        assertThat(rowCount(url, "session")).isEqualTo(1);
        assertThat(displayNameOf(url, "s-alt")).isEqualTo("Alte Sitzung");
        // V2 ergänzt die Token-Zähler; bestehende Zeilen starten bei 0.
        assertThat(sessionTokenValue(url, "s-alt", "prompt_tokens")).isZero();
        assertThat(sessionTokenValue(url, "s-alt", "completion_tokens")).isZero();
    }

    @Test
    void freshDatabaseGetsTheFullSchema(@TempDir Path dir) throws Exception {
        String url = url(dir);

        MigrateResult result = flyway(url).migrate();

        assertThat(result.migrationsExecuted).isEqualTo(9);
        MigrationInfo current = flyway(url).info().current();
        assertThat(current.getVersion().getVersion()).isEqualTo("9");
        assertThat(current.getState()).isEqualTo(MigrationState.SUCCESS);

        assertThat(tableExists(url, "chat_message")).isTrue();
        assertThat(tableExists(url, "session")).isTrue();
        assertThat(tableExists(url, "session_goal")).isTrue();
        assertThat(tableExists(url, "background_task")).isTrue();
        assertThat(tableExists(url, "skill_proposal")).isTrue();
        assertThat(columnExists(url, "session", "session_group")).isTrue();
        assertThat(columnExists(url, "session", "prompt_tokens")).isTrue();
        assertThat(columnExists(url, "session", "completion_tokens")).isTrue();
        assertThat(tableExists(url, "audit_event")).isTrue();
        assertThat(tableExists(url, "audit_anchor")).isTrue();
        assertThat(rowCount(url, "audit_anchor")).isEqualTo(1);
        // V4 ergaenzt gespeicherte Aufrufer-Kontexte und die API-Key-Rolle (P4-31).
        assertThat(columnExists(url, "api_key", "role")).isTrue();
        assertThat(columnExists(url, "cron_job", "caller_context")).isTrue();
        assertThat(columnExists(url, "background_task", "caller_context")).isTrue();
        assertThat(columnExists(url, "follow_up", "caller_context")).isTrue();
        // V5 ergaenzt Run-History und Automation-Claims (P4-27/P4-30).
        assertThat(tableExists(url, "agent_run")).isTrue();
        assertThat(tableExists(url, "automation_run")).isTrue();
        // V6 ergaenzt persistente Operator-Freigaben (Issue #61).
        assertThat(tableExists(url, "tool_approval")).isTrue();
        // V7 ergaenzt persistente MCP-Freigaben (Issue #66).
        assertThat(tableExists(url, "mcp_server_consent")).isTrue();
        assertThat(tableExists(url, "mcp_tool_consent")).isTrue();
        // V8 ergaenzt dauerhafte Zustellung und Befehls-Journale (P4-44).
        assertThat(tableExists(url, "channel_delivery")).isTrue();
        assertThat(tableExists(url, "browser_relay")).isTrue();
        assertThat(tableExists(url, "browser_command")).isTrue();
        assertThat(tableExists(url, "computer_use_session")).isTrue();
        assertThat(tableExists(url, "computer_use_command")).isTrue();
        assertThat(columnExists(url, "browser_command", "lease_expires_at")).isTrue();
        assertThat(columnExists(url, "computer_use_command", "lease_expires_at")).isTrue();
    }

    @Test
    void laterMigrationRunsOnAnExistingDatabase(@TempDir Path dir) throws Exception {
        String url = url(dir);
        createLegacySchema(url);
        insertLegacySession(url, "s-alt", "Alte Sitzung");

        // Steht für eine künftige Schemaänderung, die als V10 ausgeliefert wird.
        Path v10Dir = Files.createDirectories(dir.resolve("migration-v10"));
        Files.writeString(v10Dir.resolve("V10__add_cron_owner.sql"),
                "ALTER TABLE cron_job ADD COLUMN IF NOT EXISTS owner VARCHAR(255);\n");

        MigrateResult result = flyway(url, filesystemLocation(v10Dir)).migrate();

        assertThat(result.migrationsExecuted).isEqualTo(9);
        assertThat(flyway(url, filesystemLocation(v10Dir)).info().current().getVersion().getVersion())
                .isEqualTo("10");
        assertThat(columnExists(url, "cron_job", "owner")).isTrue();
        // Die alten Daten überleben die Migration unverändert.
        assertThat(displayNameOf(url, "s-alt")).isEqualTo("Alte Sitzung");
    }

    @Test
    void repeatedMigrationIsANoOp(@TempDir Path dir) throws Exception {
        String url = url(dir);
        flyway(url).migrate();

        MigrateResult second = flyway(url).migrate();

        assertThat(second.migrationsExecuted).isZero();
        assertThat(flyway(url).info().pending()).isEmpty();
    }

    private static Flyway flyway(String url, String... extraLocations) {
        String[] locations = new String[1 + extraLocations.length];
        locations[0] = MIGRATION_LOCATION;
        System.arraycopy(extraLocations, 0, locations, 1, extraLocations.length);
        return Flyway.configure()
                .dataSource(url, "sa", "")
                .locations(locations)
                .baselineOnMigrate(true)
                .baselineVersion("1")
                .load();
    }

    private static String filesystemLocation(Path dir) {
        return "filesystem:" + dir.toAbsolutePath().toString().replace('\\', '/');
    }

    private static String url(Path dir) {
        return "jdbc:h2:file:" + dir.resolve("jclaw").toAbsolutePath().toString().replace('\\', '/')
                + ";DB_CLOSE_ON_EXIT=FALSE";
    }

    /** Baut den Stand vor Flyway nach: das frühere schema.sql direkt ausführen. */
    private static void createLegacySchema(String url) throws SQLException {
        try (Connection connection = DriverManager.getConnection(url, "sa", "")) {
            ScriptUtils.executeSqlScript(connection, new ClassPathResource("db/migration/V1__baseline.sql"));
        }
    }

    private static void insertLegacySession(String url, String sessionId, String displayName) throws SQLException {
        try (Connection connection = DriverManager.getConnection(url, "sa", "");
             Statement statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO session (session_id, display_name, session_started_at, "
                    + "last_interaction_at, updated_at) VALUES ('" + sessionId + "', '" + displayName
                    + "', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)");
        }
    }

    private static long sessionTokenValue(String url, String sessionId, String column) throws SQLException {
        try (Connection connection = DriverManager.getConnection(url, "sa", "");
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(
                     "SELECT " + column + " FROM session WHERE session_id = '" + sessionId + "'")) {
            return rs.next() ? rs.getLong(1) : -1;
        }
    }

    private static long rowCount(String url, String table) throws SQLException {
        try (Connection connection = DriverManager.getConnection(url, "sa", "");
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT COUNT(*) FROM " + table)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static String displayNameOf(String url, String sessionId) throws SQLException {
        try (Connection connection = DriverManager.getConnection(url, "sa", "");
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(
                     "SELECT display_name FROM session WHERE session_id = '" + sessionId + "'")) {
            return rs.next() ? rs.getString(1) : null;
        }
    }

    private static boolean tableExists(String url, String table) throws SQLException {
        try (Connection connection = DriverManager.getConnection(url, "sa", "");
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(
                     "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME = '" + table.toUpperCase() + "'")) {
            rs.next();
            return rs.getInt(1) > 0;
        }
    }

    private static boolean columnExists(String url, String table, String column) throws SQLException {
        try (Connection connection = DriverManager.getConnection(url, "sa", "");
             Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery("SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS "
                     + "WHERE TABLE_NAME = '" + table.toUpperCase() + "' AND COLUMN_NAME = '" + column.toUpperCase() + "'")) {
            rs.next();
            return rs.getInt(1) > 0;
        }
    }
}
