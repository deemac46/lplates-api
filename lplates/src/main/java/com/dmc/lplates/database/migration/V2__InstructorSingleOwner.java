package com.dmc.lplates.database.migration;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/**
 * Makes the API the single owner of instructor profiles.
 * <ul>
 * <li>Name and email are no longer copied onto the profile; they are read from accounts_user.</li>
 * <li>api_instructor_id (the Django shadow link) is removed. Rows that shadowed another profile
 *     are moved, unchanged, to legacy_instructor_shadow instead of being deleted.</li>
 * <li>user_id means an accounts_user id, with one profile per user.</li>
 * <li>created_at/updated_at are stored as epoch milliseconds only.</li>
 * </ul>
 */
public class V2__InstructorSingleOwner extends BaseJavaMigration {

    private static final String SHADOW_FILTER = "api_instructor_id IS NOT NULL AND api_instructor_id <> id "
            + "AND api_instructor_id IN (SELECT id FROM accounts_instructor)";

    private static final String MILLIS = "CASE WHEN typeof(%1$s) = 'integer' THEN %1$s "
            + "ELSE COALESCE(CAST(strftime('%%s', %1$s) AS INTEGER), CAST(strftime('%%s', 'now') AS INTEGER)) * 1000 END";

    @Override
    public void migrate(Context context) throws SQLException {
        Connection connection = context.getConnection();
        try (Statement statement = connection.createStatement()) {
            if (count(statement, "SELECT COUNT(*) FROM accounts_instructor WHERE " + SHADOW_FILTER) > 0) {
                statement.executeUpdate("CREATE TABLE legacy_instructor_shadow AS "
                        + "SELECT * FROM accounts_instructor WHERE " + SHADOW_FILTER);
                statement.executeUpdate("DELETE FROM accounts_instructor "
                        + "WHERE id IN (SELECT id FROM legacy_instructor_shadow)");
            }
            if (count(statement, "SELECT COUNT(*) FROM (SELECT user_id FROM accounts_instructor "
                    + "GROUP BY user_id HAVING COUNT(*) > 1)") > 0) {
                throw new SQLException("accounts_instructor has more than one profile for the same user_id; "
                        + "reconcile the duplicates before upgrading");
            }

            statement.executeUpdate("""
                    CREATE TABLE "accounts_instructor_new" (
                        "id" INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
                        "user_id" INTEGER NOT NULL UNIQUE,
                        "approval_status" VARCHAR(20) NOT NULL DEFAULT 'pending',
                        "gender" VARCHAR(20) NOT NULL DEFAULT '',
                        "phone_number" VARCHAR(30) NOT NULL DEFAULT '',
                        "adi_number" VARCHAR(80) NULL,
                        "transmission" VARCHAR(32) NULL,
                        "years_experience" INTEGER NULL,
                        "rating" DECIMAL(3, 2) NULL,
                        "car_make" VARCHAR(100) NULL,
                        "car_model" VARCHAR(100) NULL,
                        "locations" TEXT NULL,
                        "county" VARCHAR(50) NOT NULL DEFAULT 'Dublin',
                        "areas_covered" VARCHAR(500) NOT NULL DEFAULT '',
                        "latitude" DECIMAL(9, 6) NULL,
                        "longitude" DECIMAL(9, 6) NULL,
                        "profile_picture" VARCHAR(255) NULL,
                        "description" TEXT NULL,
                        "reviews_count" INTEGER NOT NULL DEFAULT 0,
                        "agree_terms" INTEGER NOT NULL DEFAULT 0,
                        "is_available" INTEGER NOT NULL DEFAULT 1,
                        "is_archived" INTEGER NOT NULL DEFAULT 0,
                        "offers_test_car_hire" INTEGER NOT NULL DEFAULT 0,
                        "test_car_hire_price" DECIMAL(6, 2) NULL,
                        "has_adapted_vehicle" INTEGER NOT NULL DEFAULT 0,
                        "adapted_vehicle_types" TEXT NOT NULL DEFAULT '',
                        "disability_experience" TEXT NOT NULL DEFAULT '',
                        "disability_training" INTEGER NOT NULL DEFAULT 0,
                        "stripe_account_id" VARCHAR(255) NOT NULL DEFAULT '',
                        "stripe_details_submitted" INTEGER NOT NULL DEFAULT 0,
                        "stripe_charges_enabled" INTEGER NOT NULL DEFAULT 0,
                        "stripe_payouts_enabled" INTEGER NOT NULL DEFAULT 0,
                        "created_at" INTEGER NOT NULL DEFAULT (CAST(strftime('%s', 'now') AS INTEGER) * 1000),
                        "updated_at" INTEGER NOT NULL DEFAULT (CAST(strftime('%s', 'now') AS INTEGER) * 1000)
                    )
                    """);
            statement.executeUpdate("""
                    INSERT INTO accounts_instructor_new (
                        id, user_id, approval_status, gender, phone_number, adi_number, transmission,
                        years_experience, rating, car_make, car_model, locations, county, areas_covered,
                        latitude, longitude, profile_picture, description, reviews_count, agree_terms,
                        is_available, is_archived, offers_test_car_hire, test_car_hire_price,
                        has_adapted_vehicle, adapted_vehicle_types, disability_experience, disability_training,
                        stripe_account_id, stripe_details_submitted, stripe_charges_enabled,
                        stripe_payouts_enabled, created_at, updated_at)
                    SELECT
                        id, user_id, COALESCE(approval_status, 'pending'), COALESCE(gender, ''),
                        COALESCE(phone_number, ''), adi_number, transmission,
                        years_experience, rating, car_make, car_model, locations, COALESCE(county, 'Dublin'),
                        COALESCE(areas_covered, ''),
                        latitude, longitude, profile_picture, description, COALESCE(reviews_count, 0),
                        COALESCE(agree_terms, 0),
                        COALESCE(is_available, 1), COALESCE(is_archived, 0), COALESCE(offers_test_car_hire, 0),
                        test_car_hire_price,
                        COALESCE(has_adapted_vehicle, 0), COALESCE(adapted_vehicle_types, ''),
                        COALESCE(disability_experience, ''), COALESCE(disability_training, 0),
                        COALESCE(stripe_account_id, ''), COALESCE(stripe_details_submitted, 0),
                        COALESCE(stripe_charges_enabled, 0), COALESCE(stripe_payouts_enabled, 0),
                    """ + MILLIS.formatted("created_at") + ", " + MILLIS.formatted("updated_at")
                    + " FROM accounts_instructor");

            // Keep the AUTOINCREMENT high-water mark so a deleted profile's id is never reused.
            long watermark = count(statement, "SELECT COALESCE(MAX(seq), 0) FROM sqlite_sequence "
                    + "WHERE name IN ('accounts_instructor', 'accounts_instructor_new')");
            statement.executeUpdate("DROP TABLE accounts_instructor");
            statement.executeUpdate("ALTER TABLE accounts_instructor_new RENAME TO accounts_instructor");
            statement.executeUpdate("DELETE FROM sqlite_sequence WHERE name = 'accounts_instructor'");
            statement.executeUpdate("INSERT INTO sqlite_sequence (name, seq) VALUES ('accounts_instructor', "
                    + watermark + ")");
        }
    }

    private long count(Statement statement, String query) throws SQLException {
        try (ResultSet row = statement.executeQuery(query)) {
            row.next();
            return row.getLong(1);
        }
    }
}
