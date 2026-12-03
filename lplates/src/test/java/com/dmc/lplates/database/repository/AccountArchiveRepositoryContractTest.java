package com.dmc.lplates.database.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.dmc.lplates.database.migration.SchemaMigrator;

class AccountArchiveRepositoryContractTest {
    @TempDir
    Path directory;

    @Test
    void accountArchivePreservesHistoryAndArchivesOnlyThatUsersProfile() throws Exception {
        String url = fixture("account.db");
        AccountArchiveRepository repository = new AccountArchiveRepository(url);

        assertTrue(repository.archiveUser(217));
        assertFalse(repository.archiveUser(217));

        try (Connection connection = DriverManager.getConnection(url);
             Statement statement = connection.createStatement()) {
            assertValue(statement, "SELECT active FROM accounts_user WHERE id = 217", 0);
            assertValue(statement, "SELECT active FROM accounts_user WHERE id = 218", 1);
            assertValue(statement, "SELECT is_archived FROM accounts_instructor WHERE id = 42", 1);
            assertValue(statement, "SELECT is_available FROM accounts_instructor WHERE id = 42", 0);
            assertValue(statement, "SELECT is_archived FROM accounts_instructor WHERE id = 9", 0);
            assertValue(statement, "SELECT COUNT(*) FROM accounts_instructor WHERE typeof(updated_at) <> 'integer'", 0);
            assertValue(statement, "SELECT COUNT(*) FROM bookings_instructorpricing WHERE id = 501", 1);
            assertValue(statement, "SELECT COUNT(*) FROM bookings_feedback WHERE lesson_id = 75", 1);
            assertValue(statement, "SELECT COUNT(*) FROM bookings_edtprogress WHERE lesson_id = 75", 1);
            try (ResultSet row = statement.executeQuery(
                    "SELECT payment_status, stripe_payment_intent_id, notes FROM bookings_lesson WHERE id = 75")) {
                assertTrue(row.next());
                assertEquals("paid", row.getString("payment_status"));
                assertEquals("pi_keep", row.getString("stripe_payment_intent_id"));
                assertEquals("Keep history", row.getString("notes"));
            }
        }
    }

    @Test
    void profileArchiveDoesNotDisableAccountOrDeleteRates() throws Exception {
        String url = fixture("profile.db");
        AccountArchiveRepository repository = new AccountArchiveRepository(url);

        assertTrue(repository.archiveInstructor(42));
        assertFalse(repository.archiveInstructor(42));
        assertFalse(repository.archiveInstructor(999999));

        try (Connection connection = DriverManager.getConnection(url);
             Statement statement = connection.createStatement()) {
            assertValue(statement, "SELECT active FROM accounts_user WHERE id = 217", 1);
            assertValue(statement, "SELECT is_archived FROM accounts_instructor WHERE id = 42", 1);
            assertValue(statement, "SELECT is_available FROM accounts_instructor WHERE id = 42", 0);
            assertValue(statement, "SELECT is_archived FROM accounts_instructor WHERE id = 9", 0);
            assertValue(statement, "SELECT COUNT(*) FROM bookings_instructorpricing WHERE id = 501", 1);
        }
    }

    @Test
    void failedProfileUpdateRollsBackTheWholeAccountArchive() throws Exception {
        String url = fixture("rollback.db");
        try (Connection connection = DriverManager.getConnection(url);
             Statement statement = connection.createStatement()) {
            statement.executeUpdate("CREATE TRIGGER reject_archive BEFORE UPDATE ON accounts_instructor "
                    + "BEGIN SELECT RAISE(ABORT, 'reject'); END");
        }

        assertThrows(IllegalStateException.class,
                () -> new AccountArchiveRepository(url).archiveUser(217));

        try (Connection connection = DriverManager.getConnection(url);
             Statement statement = connection.createStatement()) {
            assertValue(statement, "SELECT active FROM accounts_user WHERE id = 217", 1);
            assertValue(statement, "SELECT is_archived FROM accounts_instructor WHERE id = 42", 0);
        }
    }

    private String fixture(String name) throws Exception {
        String url = "jdbc:sqlite:" + directory.resolve(name);
        SchemaMigrator.migrate(url);
        try (Connection connection = DriverManager.getConnection(url);
             Statement statement = connection.createStatement()) {
            statement.executeUpdate("INSERT INTO accounts_user (id, username, email, password, role) VALUES "
                    + "(217, 'teacher', 'teacher@example.test', 'test-only-password', 'INSTRUCTOR'), "
                    + "(218, 'other', 'other@example.test', 'test-only-password', 'INSTRUCTOR')");
            statement.executeUpdate("INSERT INTO accounts_instructor (id, user_id) VALUES (42, 217), (9, 218)");
            statement.executeUpdate("INSERT INTO bookings_instructorpricing (id, instructor_id, duration_minutes, price) "
                    + "VALUES (501, 42, 60, 55.25)");
            statement.executeUpdate("INSERT INTO bookings_lesson (id, student_id, instructor_id, scheduled_date, "
                    + "scheduled_time, payment_status, stripe_payment_intent_id, notes) "
                    + "VALUES (75, 300, 42, '2026-01-15', '10:30:00', 'paid', 'pi_keep', 'Keep history')");
            statement.executeUpdate("INSERT INTO bookings_feedback (lesson_id, author_id, rating) VALUES (75, 300, 5)");
            statement.executeUpdate("INSERT INTO bookings_edtprogress (student_id, module_number, lesson_id, completed) "
                    + "VALUES (300, 3, 75, 1)");
        }
        return url;
    }

    private void assertValue(Statement statement, String query, int expected) throws Exception {
        try (ResultSet row = statement.executeQuery(query)) {
            assertTrue(row.next());
            assertEquals(expected, row.getInt(1));
        }
    }
}
