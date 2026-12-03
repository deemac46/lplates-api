package com.dmc.lplates.database.migration;

import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Time;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/**
 * Converges every pre-Flyway database (fresh, Java-created or Django-created) on one schema.
 * It is the frozen form of the old startup DDL, so it is idempotent and written in Java;
 * every later change is a plain SQL file under db/migration.
 */
public class V1__Baseline extends BaseJavaMigration {

    private static final String LESSONS_TABLE = "bookings_lesson";
    private static final String INSTRUCTORS_TABLE = "accounts_instructor";
    private static final String EDT_PROGRESS_TABLE = "bookings_edtprogress";
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ISO_LOCAL_TIME;

    private static final String[] DDL = {
            """
            CREATE TABLE IF NOT EXISTS "accounts_instructor" (
                "id" INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
                "first_name" VARCHAR(150) NOT NULL DEFAULT '',
                "last_name" VARCHAR(150) NOT NULL DEFAULT '',
                "email" VARCHAR(254) NOT NULL DEFAULT '',
                "adi_number" VARCHAR(80) NULL,
                "transmission" VARCHAR(32) NULL,
                "rating" DECIMAL(3, 2) NULL,
                "car_make" VARCHAR(100) NULL,
                "car_model" VARCHAR(100) NULL,
                "locations" TEXT NULL,
                "profile_picture" VARCHAR(100) NULL,
                "description" TEXT NULL,
                "reviews_count" INTEGER NOT NULL DEFAULT 0,
                "created_at" DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
                "updated_at" DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
                "user_id" INTEGER NOT NULL DEFAULT 0,
                "agree_terms" INTEGER NOT NULL DEFAULT 0,
                "approval_status" VARCHAR(20) NOT NULL DEFAULT 'pending',
                "gender" VARCHAR(20) NOT NULL DEFAULT '',
                "phone_number" VARCHAR(30) NOT NULL DEFAULT '',
                "years_experience" INTEGER NULL,
                "offers_test_car_hire" INTEGER NOT NULL DEFAULT 0,
                "test_car_hire_price" DECIMAL(6, 2) NULL,
                "api_instructor_id" INTEGER NULL UNIQUE,
                "latitude" DECIMAL(9, 6) NULL,
                "longitude" DECIMAL(9, 6) NULL,
                "areas_covered" VARCHAR(500) NOT NULL DEFAULT '',
                "county" VARCHAR(50) NOT NULL DEFAULT 'Dublin',
                "is_available" INTEGER NOT NULL DEFAULT 1,
                "is_archived" INTEGER NOT NULL DEFAULT 0,
                "stripe_account_id" VARCHAR(255) NOT NULL DEFAULT '',
                "stripe_details_submitted" INTEGER NOT NULL DEFAULT 0,
                "stripe_charges_enabled" INTEGER NOT NULL DEFAULT 0,
                "stripe_payouts_enabled" INTEGER NOT NULL DEFAULT 0,
                "has_adapted_vehicle" INTEGER NOT NULL DEFAULT 0,
                "adapted_vehicle_types" TEXT NOT NULL DEFAULT '',
                "disability_experience" TEXT NOT NULL DEFAULT '',
                "disability_training" INTEGER NOT NULL DEFAULT 0
            )
            """,
            """
            CREATE TABLE IF NOT EXISTS "bookings_lesson" (
                "id" INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
                "scheduled_date" DATE NOT NULL,
                "scheduled_time" TIME NOT NULL,
                "duration_minutes" INTEGER NOT NULL DEFAULT 60,
                "status" VARCHAR(20) NOT NULL DEFAULT 'pending',
                "payment_status" VARCHAR(20) NOT NULL DEFAULT 'unpaid',
                "stripe_checkout_session_id" VARCHAR(255) NOT NULL DEFAULT '',
                "stripe_payment_intent_id" VARCHAR(255) NOT NULL DEFAULT '',
                "stripe_charge_id" VARCHAR(255) NOT NULL DEFAULT '',
                "stripe_refund_id" VARCHAR(255) NOT NULL DEFAULT '',
                "platform_fee_amount" DECIMAL(8, 2) NOT NULL DEFAULT 0,
                "instructor_payout_amount" DECIMAL(8, 2) NOT NULL DEFAULT 0,
                "price" DECIMAL(6, 2) NOT NULL DEFAULT 0.00,
                "currency" VARCHAR(3) NOT NULL DEFAULT 'EUR',
                "lesson_type" VARCHAR(20) NOT NULL DEFAULT 'lesson',
                "notes" TEXT NOT NULL DEFAULT '',
                "edt_module" VARCHAR(10) NOT NULL DEFAULT '',
                "edt_completed" INTEGER NOT NULL DEFAULT 0,
                "cancellation_reason" TEXT NOT NULL DEFAULT '',
                "created_at" DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
                "updated_at" DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
                "instructor_id" INTEGER NULL,
                "instructor_name" VARCHAR(200) NOT NULL DEFAULT '',
                "external_booking_id" INTEGER NULL,
                "student_id" INTEGER NOT NULL DEFAULT 0
            )
            """,
            """
            CREATE TABLE IF NOT EXISTS "bookings_instructorpricing" (
                "id" INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
                "duration_minutes" INTEGER NOT NULL,
                "price" DECIMAL(6, 2) NOT NULL,
                "instructor_id" INTEGER NOT NULL,
                "api_pricing_id" INTEGER NULL UNIQUE,
                UNIQUE ("instructor_id", "duration_minutes")
            )
            """,
            """
            CREATE TABLE IF NOT EXISTS "bookings_feedback" (
                "id" INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
                "rating" INTEGER NOT NULL,
                "comment" TEXT NOT NULL DEFAULT '',
                "created_at" DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
                "author_id" INTEGER NOT NULL,
                "lesson_id" INTEGER NOT NULL UNIQUE
            )
            """,
            """
            CREATE TABLE IF NOT EXISTS "bookings_edtprogress" (
                "id" INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
                "student_id" INTEGER NOT NULL,
                "module_number" INTEGER NOT NULL,
                "module_name" VARCHAR(100) NOT NULL DEFAULT '',
                "completed" INTEGER NOT NULL DEFAULT 0,
                "lesson_id" INTEGER NULL,
                "completed_at" DATETIME NULL,
                "note" TEXT NOT NULL DEFAULT '',
                "logged_by_instructor_id" INTEGER NULL,
                "logged_at" DATETIME NULL,
                UNIQUE ("student_id", "module_number")
            )
            """,
            """
            CREATE TABLE IF NOT EXISTS "accounts_user" (
                "id" INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
                "username" VARCHAR(150) NOT NULL UNIQUE,
                "first_name" VARCHAR(150) NOT NULL DEFAULT '',
                "last_name" VARCHAR(150) NOT NULL DEFAULT '',
                "email" VARCHAR(254) NOT NULL UNIQUE,
                "password" VARCHAR(255) NOT NULL,
                "role" VARCHAR(20) NOT NULL DEFAULT 'LEARNER',
                "active" INTEGER NOT NULL DEFAULT 1,
                "created_at" DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
            )
            """
        };

    @Override
    public void migrate(Context context) throws SQLException {
        Connection connection = context.getConnection();
        for (String sql : DDL) {
            try (PreparedStatement stmt = connection.prepareStatement(sql)) {
                stmt.executeUpdate();
            }
        }
        ensureColumn(connection, INSTRUCTORS_TABLE, "first_name", "VARCHAR(150) NOT NULL DEFAULT ''");
        ensureColumn(connection, INSTRUCTORS_TABLE, "last_name", "VARCHAR(150) NOT NULL DEFAULT ''");
        ensureColumn(connection, INSTRUCTORS_TABLE, "email", "VARCHAR(254) NOT NULL DEFAULT ''");
        ensureColumn(connection, INSTRUCTORS_TABLE, "api_instructor_id", "INTEGER NULL");
        ensureColumn(connection, INSTRUCTORS_TABLE, "has_adapted_vehicle", "INTEGER NOT NULL DEFAULT 0");
        ensureColumn(connection, INSTRUCTORS_TABLE, "adapted_vehicle_types", "TEXT NOT NULL DEFAULT ''");
        ensureColumn(connection, INSTRUCTORS_TABLE, "disability_experience", "TEXT NOT NULL DEFAULT ''");
        ensureColumn(connection, INSTRUCTORS_TABLE, "disability_training", "INTEGER NOT NULL DEFAULT 0");
        ensureColumn(connection, LESSONS_TABLE, "instructor_name", "VARCHAR(200) NOT NULL DEFAULT ''");
        ensureColumn(connection, LESSONS_TABLE, "external_booking_id", "INTEGER NULL");
        ensureColumn(connection, LESSONS_TABLE, "booking_revision", "INTEGER NOT NULL DEFAULT 0");
        ensureColumn(connection, EDT_PROGRESS_TABLE, "note", "TEXT NOT NULL DEFAULT ''");
        ensureColumn(connection, EDT_PROGRESS_TABLE, "logged_by_instructor_id", "INTEGER NULL");
        ensureColumn(connection, EDT_PROGRESS_TABLE, "logged_at", "DATETIME NULL");
        ensureColumn(connection, INSTRUCTORS_TABLE, "is_available", "INTEGER NOT NULL DEFAULT 1");
        ensureColumn(connection, INSTRUCTORS_TABLE, "is_archived", "INTEGER NOT NULL DEFAULT 0");
        ensureColumn(connection, INSTRUCTORS_TABLE, "stripe_account_id", "VARCHAR(255) NOT NULL DEFAULT ''");
        ensureColumn(connection, INSTRUCTORS_TABLE, "stripe_details_submitted", "INTEGER NOT NULL DEFAULT 0");
        ensureColumn(connection, INSTRUCTORS_TABLE, "stripe_charges_enabled", "INTEGER NOT NULL DEFAULT 0");
        ensureColumn(connection, INSTRUCTORS_TABLE, "stripe_payouts_enabled", "INTEGER NOT NULL DEFAULT 0");
        ensureColumn(connection, LESSONS_TABLE, "stripe_checkout_session_id", "VARCHAR(255) NOT NULL DEFAULT ''");
        ensureColumn(connection, LESSONS_TABLE, "stripe_payment_intent_id", "VARCHAR(255) NOT NULL DEFAULT ''");
        ensureColumn(connection, LESSONS_TABLE, "stripe_charge_id", "VARCHAR(255) NOT NULL DEFAULT ''");
        ensureColumn(connection, LESSONS_TABLE, "stripe_refund_id", "VARCHAR(255) NOT NULL DEFAULT ''");
        ensureColumn(connection, LESSONS_TABLE, "platform_fee_amount", "DECIMAL(8, 2) NOT NULL DEFAULT 0");
        ensureColumn(connection, LESSONS_TABLE, "instructor_payout_amount", "DECIMAL(8, 2) NOT NULL DEFAULT 0");
        normaliseLegacyLessonTimes(connection);
    }

    /** Rewrites epoch-millis scheduled_date/scheduled_time values (from older JDBC writes) as ISO text. */
    private void normaliseLegacyLessonTimes(Connection connection) throws SQLException {
        String select = "SELECT id, scheduled_date, scheduled_time FROM \"" + LESSONS_TABLE + "\" " +
                "WHERE typeof(scheduled_date) = 'integer' OR typeof(scheduled_time) = 'integer'";
        String update = "UPDATE \"" + LESSONS_TABLE + "\" SET scheduled_date = ?, scheduled_time = ? WHERE id = ?";
        int fixed = 0;
        try (PreparedStatement selectStmt = connection.prepareStatement(select);
             ResultSet rs = selectStmt.executeQuery();
             PreparedStatement updateStmt = connection.prepareStatement(update)) {
            while (rs.next()) {
                LocalDate date = readLocalDate(rs, "scheduled_date");
                LocalTime time = readLocalTime(rs, "scheduled_time");
                updateStmt.setString(1, date != null ? date.toString() : null);
                updateStmt.setString(2, time != null ? time.format(TIME_FORMAT) : null);
                updateStmt.setLong(3, rs.getLong("id"));
                fixed += updateStmt.executeUpdate();
            }
        }
        if (fixed > 0) {
            System.out.println("Normalised scheduled_date/scheduled_time on " + fixed + " lesson row(s).");
        }
    }

    private static LocalDate readLocalDate(ResultSet rs, String column) throws SQLException {
        Object value = rs.getObject(column);
        if (value == null) return null;
        if (value instanceof Number number) return new Date(number.longValue()).toLocalDate();
        String text = value.toString().trim();
        if (text.isEmpty()) return null;
        try {
            return LocalDate.parse(text);
        } catch (DateTimeParseException e) {
            return new Date(Long.parseLong(text)).toLocalDate();
        }
    }

    private static LocalTime readLocalTime(ResultSet rs, String column) throws SQLException {
        Object value = rs.getObject(column);
        if (value == null) return null;
        if (value instanceof Number number) return new Time(number.longValue()).toLocalTime();
        String text = value.toString().trim();
        if (text.isEmpty()) return null;
        try {
            return LocalTime.parse(text);
        } catch (DateTimeParseException e) {
            return new Time(Long.parseLong(text)).toLocalTime();
        }
    }

    private void ensureColumn(Connection connection, String tableName, String columnName, String columnDefinition)
            throws SQLException {
        String query = "PRAGMA table_info(\"" + tableName + "\")";
        try (PreparedStatement statement = connection.prepareStatement(query);
             ResultSet resultSet = statement.executeQuery()) {
            while (resultSet.next()) {
                if (columnName.equalsIgnoreCase(resultSet.getString("name"))) {
                    return;
                }
            }
        }
        String alter = "ALTER TABLE \"" + tableName + "\" ADD COLUMN \"" + columnName + "\" " + columnDefinition;
        try (PreparedStatement statement = connection.prepareStatement(alter)) {
            statement.executeUpdate();
        }
    }
}
