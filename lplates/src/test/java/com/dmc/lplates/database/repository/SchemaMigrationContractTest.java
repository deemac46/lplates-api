package com.dmc.lplates.database.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Date;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Time;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import com.dmc.lplates.database.migration.SchemaMigrator;
import com.dmc.lplates.inbound.dtos.PayoutAccount;
import com.dmc.lplates.inbound.models.Instructor;

class SchemaMigrationContractTest {

    private static final long CREATED_MILLIS = 1785788381921L;

    @TempDir
    Path tempDir;

    @Test
    void configuredBootstrapPasswordIsUsedOnlyForTheFirstAdmin() {
        String url = "jdbc:sqlite:" + tempDir.resolve("bootstrap.db");
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        when(encoder.encode("staging-only-test-password")).thenReturn("configured-password-hash");
        UserRepositoryHandler users = new UserRepositoryHandler(encoder, url);
        ReflectionTestUtils.setField(users, "bootstrapAdminPassword", "staging-only-test-password");

        users.migrateSchema();
        assertEquals("configured-password-hash", users.findByUsername("admin").getPassword());

        ReflectionTestUtils.setField(users, "bootstrapAdminPassword", "replacement-test-password");
        users.migrateSchema();
        assertEquals("configured-password-hash", users.findByUsername("admin").getPassword());
        assertEquals(1, users.getAllUsers().size());
    }

    @Test
    void freshSchemaIsRepeatableAndKeepsNamesOnlyOnTheAccount() throws Exception {
        String url = "jdbc:sqlite:" + tempDir.resolve("fresh.db");
        UserRepositoryHandler users = users(url);
        users.migrateSchema();
        seedLesson(url, "'2026-01-15'", "'10:30:00'");
        List<String> before = schema(url);

        users.migrateSchema();
        new BookingRepositoryHandler(url).migrateSchema();

        assertEquals(before, schema(url));
        assertLessonPreserved(url);
        assertEquals(1, users.getAllUsers().size());
        assertNotNull(users.findByUsername("admin"));
        List<String> profileColumns = columns(url, "accounts_instructor");
        for (String copied : List.of("first_name", "last_name", "email", "api_instructor_id")) {
            assertFalse(profileColumns.contains(copied), copied);
        }
    }

    @Test
    void sharedDevelopmentSchemaUpgradesWithoutLosingRowsOrIdentity() throws Exception {
        String url = "jdbc:sqlite:" + tempDir.resolve("legacy.db");
        legacySchema(url, false);
        try (Connection connection = DriverManager.getConnection(url);
             Statement statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO accounts_user (id, username, first_name, last_name, email, password, role) "
                    + "VALUES (300, 'pat', 'Pat', 'Teacher', 'pat@example.test', 'x', 'INSTRUCTOR')");
            statement.executeUpdate("INSERT INTO accounts_customuser (id, password, is_superuser, is_staff, is_active, "
                    + "date_joined, email, api_user_id, role) VALUES "
                    + "(7, 'x', 0, 0, 1, '2026-01-01 00:00:00', 'pat@example.test', 300, 'INSTRUCTOR')");
            // Profile 42 is the API's own row; its link column points nowhere, as in the real data.
            statement.executeUpdate(legacyInstructor(42, 300, "300", "'Keep profile'", "'[\"dublin\"]'",
                    String.valueOf(CREATED_MILLIS), "'2026-09-16 21:27:09.106954'", "'acct_keep'"));
            // Profile 43 is Django's shadow of 42, owned by a Django user id rather than an API user id.
            statement.executeUpdate(legacyInstructor(43, 7, "42", "'Shadow copy'", "'Dublin'",
                    "'2026-09-16 21:27:09'", "'2026-09-16 21:27:09'", "''"));
            statement.executeUpdate(legacyInstructor(60, 999, "NULL", "NULL", "NULL", "1", "1", "''"));
            statement.executeUpdate("DELETE FROM accounts_instructor WHERE id = 60");
            statement.executeUpdate(
                    "INSERT INTO bookings_instructorpricing (instructor_id, duration_minutes, price) VALUES (42, 60, 55)");
            statement.executeUpdate(
                    "INSERT INTO bookings_edtprogress (student_id, module_number, completed) VALUES (99, 3, 1)");
        }
        seedLesson(url, String.valueOf(Date.valueOf("2026-01-15").getTime()),
                String.valueOf(Time.valueOf("10:30:00").getTime()));

        SchemaMigrator.migrate(url);
        List<String> before = schema(url);
        SchemaMigrator.migrate(url);

        assertEquals(before, schema(url));
        assertLessonPreserved(url);
        InstructorRepositoryHandler instructors = new InstructorRepositoryHandler(url);
        Instructor profile = instructors.getInstructorById(42L);
        assertEquals("Pat", profile.getFirstName());
        assertEquals("Teacher", profile.getLastName());
        assertEquals("pat@example.test", profile.getEmail());
        assertEquals(300L, profile.getUserId());
        assertEquals("Keep profile", profile.getDescription());
        assertEquals(List.of("dublin"), profile.getLocations());
        assertEquals(CREATED_MILLIS, profile.getCreatedAt().getTime());
        assertEquals(1789594029000L, profile.getUpdatedAt().getTime());
        PayoutAccount payout = instructors.getPayoutAccount(42);
        assertEquals("acct_keep", payout.stripeAccountId());
        assertEquals("pat@example.test", payout.email());
        assertNull(instructors.getInstructorById(43L));
        assertEquals(1, instructors.getAllInstructors().size());
        try (Connection connection = DriverManager.getConnection(url);
             Statement statement = connection.createStatement()) {
            assertValue(statement, "SELECT COUNT(*) FROM legacy_instructor_shadow WHERE id = 43 AND user_id = 7", 1);
            assertValue(statement, "SELECT COUNT(*) FROM accounts_instructor "
                    + "WHERE typeof(created_at) <> 'integer' OR typeof(updated_at) <> 'integer'", 0);
            assertValue(statement, "SELECT price FROM bookings_instructorpricing WHERE instructor_id = 42", 55);
            assertValue(statement, "SELECT completed FROM bookings_edtprogress WHERE student_id = 99", 1);
        }
        Instructor next = new Instructor();
        next.setUserId(301L);
        assertTrue(instructors.createInstructor(next) > 60, "a deleted profile id must never be reused");
    }

    @Test
    void duplicateProfilesForOneUserStopTheUpgradeWithoutChangingThem() throws Exception {
        String url = "jdbc:sqlite:" + tempDir.resolve("duplicates.db");
        legacySchema(url, true);
        try (Connection connection = DriverManager.getConnection(url);
             Statement statement = connection.createStatement()) {
            statement.executeUpdate(legacyInstructor(1, 300, "NULL", "'first'", "NULL", "1", "1", "''"));
            statement.executeUpdate(legacyInstructor(2, 300, "NULL", "'second'", "NULL", "1", "1", "''"));
        }

        assertThrows(IllegalStateException.class, () -> SchemaMigrator.migrate(url));

        try (Connection connection = DriverManager.getConnection(url);
             Statement statement = connection.createStatement()) {
            assertValue(statement, "SELECT COUNT(*) FROM accounts_instructor", 2);
        }
        assertTrue(columns(url, "accounts_instructor").contains("api_instructor_id"));
    }

    @Test
    void migrationFailureIsReportedInsteadOfReturningSuccess() throws Exception {
        String url = "jdbc:sqlite:" + tempDir.resolve("invalid.db");
        try (Connection connection = DriverManager.getConnection(url);
             Statement statement = connection.createStatement()) {
            statement.executeUpdate("CREATE TABLE bookings_lesson (id INTEGER PRIMARY KEY)");
        }

        assertThrows(IllegalStateException.class,
                () -> new BookingRepositoryHandler(url).migrateSchema());
        assertEquals(List.of("id"), columns(url, "bookings_lesson"));
    }

    @Test
    void rebuildDropsOnlyApiTablesAndKeepsABackupCopy() throws Exception {
        Path database = tempDir.resolve("reset.db");
        String url = "jdbc:sqlite:" + database;
        SchemaMigrator.migrate(url);
        seedLesson(url, "'2026-01-15'", "'10:30:00'");
        try (Connection connection = DriverManager.getConnection(url);
             Statement statement = connection.createStatement()) {
            statement.executeUpdate("CREATE TABLE someone_elses_table (id INTEGER PRIMARY KEY)");
            statement.executeUpdate("INSERT INTO someone_elses_table VALUES (5)");
        }

        String backup = SchemaMigrator.rebuild(url);

        try (Connection connection = DriverManager.getConnection(url);
             Statement statement = connection.createStatement()) {
            assertValue(statement, "SELECT COUNT(*) FROM bookings_lesson", 0);
            assertValue(statement, "SELECT id FROM someone_elses_table", 5);
        }
        assertLessonPreserved("jdbc:sqlite:" + backup);
    }

    private UserRepositoryHandler users(String url) {
        PasswordEncoder encoder = mock(PasswordEncoder.class);
        when(encoder.encode("admin123")).thenReturn("test-only-encoded-password");
        return new UserRepositoryHandler(encoder, url);
    }

    private void legacySchema(String url, boolean allowDuplicateOwners) throws Exception {
        String script;
        try (var resource = getClass().getResourceAsStream("/legacy/shared-dev-schema.sql")) {
            script = new String(resource.readAllBytes(), StandardCharsets.UTF_8);
        }
        if (allowDuplicateOwners) {
            script = script.replace("\"user_id\" bigint NOT NULL UNIQUE REFERENCES", "\"user_id\" bigint NOT NULL REFERENCES");
        }
        try (Connection connection = DriverManager.getConnection(url);
             Statement statement = connection.createStatement()) {
            for (String sql : script.split("-- next")) {
                if (sql.contains("CREATE")) {
                    statement.executeUpdate(sql);
                }
            }
        }
    }

    private String legacyInstructor(int id, int userId, String link, String description, String locations,
                                    String createdAt, String updatedAt, String stripeAccount) {
        return "INSERT INTO accounts_instructor (id, user_id, api_instructor_id, description, locations, "
                + "reviews_count, created_at, updated_at, agree_terms, approval_status, gender, phone_number, "
                + "offers_test_car_hire, areas_covered, county, stripe_account_id, stripe_details_submitted, "
                + "stripe_charges_enabled, stripe_payouts_enabled) VALUES (" + id + ", " + userId + ", " + link
                + ", " + description + ", " + locations + ", 0, " + createdAt + ", " + updatedAt
                + ", 1, 'approved', '', '', 0, '', 'Dublin', " + stripeAccount + ", 0, 0, 0)";
    }

    private void seedLesson(String url, String date, String time) throws Exception {
        try (Connection connection = DriverManager.getConnection(url);
             Statement statement = connection.createStatement()) {
            statement.executeUpdate(
                    "INSERT INTO bookings_lesson (id, scheduled_date, scheduled_time, student_id, instructor_id, "
                            + "notes, payment_status) VALUES (75, " + date + ", " + time + ", 99, 42, "
                            + "'Keep this lesson', 'paid')");
        }
    }

    private void assertLessonPreserved(String url) throws Exception {
        try (Connection connection = DriverManager.getConnection(url);
             Statement statement = connection.createStatement();
             ResultSet row = statement.executeQuery(
                     "SELECT *, typeof(scheduled_date) AS date_type, typeof(scheduled_time) AS time_type "
                             + "FROM bookings_lesson WHERE id = 75")) {
            assertTrue(row.next());
            assertEquals("2026-01-15", row.getString("scheduled_date"));
            assertEquals("10:30:00", row.getString("scheduled_time"));
            assertEquals("text", row.getString("date_type"));
            assertEquals("text", row.getString("time_type"));
            assertEquals("Keep this lesson", row.getString("notes"));
            assertEquals("paid", row.getString("payment_status"));
            assertEquals(99, row.getInt("student_id"));
            assertEquals(42, row.getInt("instructor_id"));
            assertEquals("", row.getString("stripe_checkout_session_id"));
            assertEquals(0, row.getInt("platform_fee_amount"));
        }
    }

    private void assertValue(Statement statement, String query, int expected) throws Exception {
        try (ResultSet row = statement.executeQuery(query)) {
            assertTrue(row.next());
            assertEquals(expected, row.getInt(1));
        }
    }

    private List<String> columns(String url, String table) throws Exception {
        List<String> columns = new ArrayList<>();
        try (Connection connection = DriverManager.getConnection(url);
             Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery("PRAGMA table_info(" + table + ")")) {
            while (rows.next()) {
                columns.add(rows.getString("name"));
            }
        }
        return columns;
    }

    private List<String> schema(String url) throws Exception {
        List<String> definitions = new ArrayList<>();
        try (Connection connection = DriverManager.getConnection(url);
             Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery(
                     "SELECT name, sql FROM sqlite_master WHERE sql IS NOT NULL ORDER BY name")) {
            while (rows.next()) {
                definitions.add(rows.getString("name") + ":" + rows.getString("sql"));
            }
        }
        return definitions;
    }
}
