package com.dmc.lplates.database.migration;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.FlywayException;

/**
 * The only place that changes the API database schema.
 * To add or change a column, add the next db/migration/V{n}__description.sql file.
 */
public final class SchemaMigrator {

    private static final Set<String> OWNED_TABLES = Set.of(
            "accounts_user", "accounts_instructor", "bookings_lesson", "bookings_instructorpricing",
            "bookings_feedback", "bookings_edtprogress", "legacy_instructor_shadow", "flyway_schema_history");

    private SchemaMigrator() {
    }

    public static void migrate(String jdbcUrl) {
        try {
            Flyway.configure()
                    .dataSource(jdbcUrl, null, null)
                    .locations("classpath:db/migration")
                    .javaMigrations(new V1__Baseline(), new V2__InstructorSingleOwner())
                    // Version 0 marks a pre-Flyway database as "known" while still letting V1 converge it.
                    .baselineOnMigrate(true)
                    .baselineVersion("0")
                    .load()
                    .migrate();
        } catch (FlywayException error) {
            throw new IllegalStateException("Schema migration failed", error);
        }
    }

    /**
     * Drops every API-owned table and recreates the schema from the migrations.
     * A consistent copy is written next to the database first; tables this API does not own are left alone.
     *
     * @return the path of the backup copy, or null for an in-memory database
     */
    public static String rebuild(String jdbcUrl) {
        String backup = backupPath(jdbcUrl);
        try (Connection connection = DriverManager.getConnection(jdbcUrl);
             Statement statement = connection.createStatement()) {
            if (backup != null) {
                statement.execute("VACUUM INTO '" + backup.replace("'", "''") + "'");
            }
            List<String> tables = new ArrayList<>();
            try (ResultSet rows = statement.executeQuery(
                    "SELECT name FROM sqlite_master WHERE type = 'table'")) {
                while (rows.next()) {
                    if (OWNED_TABLES.contains(rows.getString(1))) {
                        tables.add(rows.getString(1));
                    }
                }
            }
            connection.setAutoCommit(false);
            for (String table : tables) {
                statement.executeUpdate("DROP TABLE \"" + table + "\"");
            }
            connection.commit();
        } catch (SQLException error) {
            throw new IllegalStateException("Could not reset the API database", error);
        }
        migrate(jdbcUrl);
        return backup;
    }

    private static String backupPath(String jdbcUrl) {
        String file = jdbcUrl.replaceFirst("^jdbc:sqlite:", "");
        if (file.isBlank() || file.startsWith(":memory:") || file.startsWith("file:")) {
            return null;
        }
        String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS"));
        int dot = file.lastIndexOf('.');
        return dot > Math.max(file.lastIndexOf('/'), file.lastIndexOf('\\'))
                ? file.substring(0, dot) + ".before-reset-" + stamp + file.substring(dot)
                : file + ".before-reset-" + stamp;
    }
}
