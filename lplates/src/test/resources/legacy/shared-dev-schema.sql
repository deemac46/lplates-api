-- Schema of the shared Django/Java development database as it stood before Flyway (structure only, no data).
-- SchemaMigrationContractTest upgrades a database built from this file.

CREATE TABLE "accounts_countywaitlist" ("id" integer NOT NULL PRIMARY KEY AUTOINCREMENT, "email" varchar(254) NOT NULL, "county" varchar(50) NOT NULL, "role" varchar(20) NOT NULL, "created_at" datetime NOT NULL);
-- next
CREATE TABLE "accounts_customuser" ("id" integer NOT NULL PRIMARY KEY AUTOINCREMENT, "password" varchar(128) NOT NULL, "last_login" datetime NULL, "is_superuser" bool NOT NULL, "is_staff" bool NOT NULL, "is_active" bool NOT NULL, "date_joined" datetime NOT NULL, "first_name" varchar(128) NULL, "last_name" varchar(128) NULL, "email" varchar(254) NOT NULL UNIQUE, "username" varchar(254) NULL UNIQUE, "api_user_id" integer NULL UNIQUE, "role" varchar(20) NOT NULL);
-- next
CREATE TABLE "accounts_instructor" ("id" integer NOT NULL PRIMARY KEY AUTOINCREMENT, "adi_number" varchar(80) NULL, "transmission" varchar(32) NULL, "rating" decimal NULL, "car_make" varchar(100) NULL, "car_model" varchar(100) NULL, "locations" text NULL, "profile_picture" varchar(100) NULL, "description" text NULL, "reviews_count" integer NOT NULL, "created_at" datetime NOT NULL, "updated_at" datetime NOT NULL, "user_id" bigint NOT NULL UNIQUE REFERENCES "accounts_customuser" ("id") DEFERRABLE INITIALLY DEFERRED, "agree_terms" bool NOT NULL, "approval_status" varchar(20) NOT NULL, "gender" varchar(20) NOT NULL, "phone_number" varchar(30) NOT NULL, "years_experience" integer unsigned NULL CHECK ("years_experience" >= 0), "offers_test_car_hire" bool NOT NULL, "test_car_hire_price" decimal NULL, "api_instructor_id" integer NULL UNIQUE, "latitude" decimal NULL, "longitude" decimal NULL, "areas_covered" varchar(500) NOT NULL, "county" varchar(50) NOT NULL, "stripe_account_id" varchar(255) NOT NULL, "stripe_details_submitted" bool NOT NULL, "stripe_charges_enabled" bool NOT NULL, "stripe_payouts_enabled" bool NOT NULL, first_name varchar(150) NOT NULL DEFAULT '', last_name varchar(150) NOT NULL DEFAULT '', email varchar(254) NOT NULL DEFAULT '', has_adapted_vehicle bool NOT NULL DEFAULT 0, adapted_vehicle_types text NOT NULL DEFAULT '', disability_experience text NOT NULL DEFAULT '', disability_training bool NOT NULL DEFAULT 0, "is_available" INTEGER NOT NULL DEFAULT 1, "is_archived" INTEGER NOT NULL DEFAULT 0);
-- next
CREATE TABLE "accounts_user" (
    "id" INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
    "username" VARCHAR(150) NOT NULL UNIQUE,
    "first_name" VARCHAR(150) NOT NULL DEFAULT '',
    "last_name" VARCHAR(150) NOT NULL DEFAULT '',
    "email" VARCHAR(254) NOT NULL UNIQUE,
    "password" VARCHAR(255) NOT NULL,
    "role" VARCHAR(20) NOT NULL DEFAULT 'LEARNER',
    "active" INTEGER NOT NULL DEFAULT 1,
    "created_at" DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP
);
-- next
CREATE TABLE "bookings_edtprogress" (
    "id" INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
    "student_id" INTEGER NOT NULL,
    "module_number" INTEGER NOT NULL,
    "module_name" VARCHAR(100) NOT NULL DEFAULT '',
    "completed" INTEGER NOT NULL DEFAULT 0,
    "lesson_id" INTEGER NULL,
    "completed_at" DATETIME NULL, "note" TEXT NOT NULL DEFAULT '', "logged_by_instructor_id" INTEGER NULL, "logged_at" DATETIME NULL,
    UNIQUE ("student_id", "module_number")
);
-- next
CREATE TABLE "bookings_feedback" (
    "id" INTEGER NOT NULL PRIMARY KEY AUTOINCREMENT,
    "rating" INTEGER NOT NULL,
    "comment" TEXT NOT NULL DEFAULT '',
    "created_at" DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    "author_id" INTEGER NOT NULL,
    "lesson_id" INTEGER NOT NULL UNIQUE
);
-- next
CREATE TABLE "bookings_instructorpricing" ("id" integer NOT NULL PRIMARY KEY AUTOINCREMENT, "duration_minutes" integer unsigned NOT NULL CHECK ("duration_minutes" >= 0), "price" decimal NOT NULL, "instructor_id" bigint NOT NULL REFERENCES "accounts_instructor" ("id") DEFERRABLE INITIALLY DEFERRED, "api_pricing_id" integer NULL UNIQUE);
-- next
CREATE TABLE "bookings_lesson" (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                student_id INTEGER NOT NULL,
                instructor_id INTEGER NULL,
                instructor_name VARCHAR(200) DEFAULT '' NOT NULL,
                external_booking_id INTEGER NULL,
                scheduled_date DATE NOT NULL,
                scheduled_time TIME NOT NULL,
                duration_minutes INTEGER DEFAULT 60 NOT NULL,
                status VARCHAR(20) DEFAULT 'pending' NOT NULL,
                payment_status VARCHAR(20) DEFAULT 'unpaid' NOT NULL,
                price DECIMAL(6, 2) DEFAULT 0.00 NOT NULL,
                currency VARCHAR(3) DEFAULT 'EUR' NOT NULL,
                lesson_type VARCHAR(20) DEFAULT 'lesson' NOT NULL,
                notes TEXT DEFAULT '' NOT NULL,
                edt_module VARCHAR(10) DEFAULT '' NOT NULL,
                edt_completed INTEGER DEFAULT 0 NOT NULL,
                cancellation_reason TEXT DEFAULT '' NOT NULL,
                created_at DATETIME DEFAULT CURRENT_TIMESTAMP NOT NULL,
                updated_at DATETIME DEFAULT CURRENT_TIMESTAMP NOT NULL
            , stripe_checkout_session_id VARCHAR(255) NOT NULL DEFAULT '', stripe_payment_intent_id VARCHAR(255) NOT NULL DEFAULT '', stripe_charge_id VARCHAR(255) NOT NULL DEFAULT '', stripe_refund_id VARCHAR(255) NOT NULL DEFAULT '', platform_fee_amount DECIMAL NOT NULL DEFAULT 0, instructor_payout_amount DECIMAL NOT NULL DEFAULT 0, "booking_revision" INTEGER NOT NULL DEFAULT 0);
-- next
CREATE TABLE instructors (
  instructorId INTEGER PRIMARY KEY,
  licenseId INTEGER,
  firstName TEXT,
  lastName TEXT,
  email TEXT,
  phoneNumber TEXT,
  specialization TEXT,
  transmission TEXT,
  rating REAL,
  carMake TEXT,
  carModel TEXT,
  locations TEXT,
  bookings TEXT,
  createdAt TEXT,
  updatedAt TEXT
, adiNumber TEXT, approvalStatus TEXT DEFAULT 'pending', gender TEXT DEFAULT '', yearsExperience INTEGER, profilePicture TEXT, description TEXT, reviewsCount INTEGER DEFAULT 0, agreeTerms INTEGER DEFAULT 0);
-- next
CREATE INDEX "bookings_instructorpricing_instructor_id_9ffc9d7b" ON "bookings_instructorpricing" ("instructor_id");
-- next
CREATE UNIQUE INDEX "bookings_instructorpricing_instructor_id_duration_minutes_fd7f4d52_uniq" ON "bookings_instructorpricing" ("instructor_id", "duration_minutes");
-- next
