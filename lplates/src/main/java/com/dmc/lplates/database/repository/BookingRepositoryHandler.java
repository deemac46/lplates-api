package com.dmc.lplates.database.repository;

import java.sql.Connection;
import java.sql.Date;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Time;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;
import org.sqlite.SQLiteErrorCode;
import org.sqlite.SQLiteException;

import com.dmc.lplates.inbound.dtos.LessonPayment;
import com.dmc.lplates.inbound.models.Booking;
import com.dmc.lplates.inbound.models.EdtProgress;
import com.dmc.lplates.inbound.models.Feedback;
import com.dmc.lplates.inbound.models.InstructorPricing;
import com.dmc.lplates.database.migration.SchemaMigrator;
import com.dmc.lplates.service.ConflictException;
import com.dmc.lplates.service.ResourceNotFoundException;

import jakarta.annotation.PostConstruct;

@Repository
public class BookingRepositoryHandler implements BookingRepository,
        InstructorPricingRepository, FeedbackRepository, EdtProgressRepository {

    private final String dbUrl;
    private static final String LESSONS_TABLE = "bookings_lesson";
    private static final String PRICING_TABLE = "bookings_instructorpricing";
    private static final String FEEDBACK_TABLE = "bookings_feedback";
    private static final String EDT_PROGRESS_TABLE = "bookings_edtprogress";
    // Django reads these columns as ISO text; JDBC setDate/setTime would store epoch millis it cannot parse.
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ISO_LOCAL_TIME;

    public BookingRepositoryHandler(@Value("${app.database.url}") String dbUrl) {
        this.dbUrl = dbUrl;
    }

    @PostConstruct
    public void migrateSchema() {
        SchemaMigrator.migrate(dbUrl);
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

    public Connection connect() {
        try {
            Connection connection = DriverManager.getConnection(dbUrl);
            try (var statement = connection.createStatement()) {
                statement.execute("PRAGMA busy_timeout = 10000");
            } catch (SQLException error) {
                connection.close();
                throw error;
            }
            return connection;
        } catch (SQLException e) {
            throw new IllegalStateException("Failed to connect to booking storage", e);
        }
    }

    // =========================================================================
    // BookingRepository (Lessons)
    // =========================================================================

    @Override
    public void insertRecord(Booking lesson) {
        if (lesson.getDurationMinutes() <= 0) {
            lesson.setDurationMinutes(60);
        }
        String query = "INSERT INTO \"" + LESSONS_TABLE + "\" " +
                "(scheduled_date, scheduled_time, duration_minutes, status, payment_status, " +
                "price, currency, lesson_type, notes, edt_module, edt_completed, cancellation_reason, " +
                "created_at, updated_at, instructor_id, student_id) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

        bookingTransaction(connection -> {
            rejectOverlap(connection, lesson, null);
            try (PreparedStatement statement = connection.prepareStatement(query, PreparedStatement.RETURN_GENERATED_KEYS)) {

            java.time.LocalDate scheduledDate = lesson.getScheduledDate() != null ? lesson.getScheduledDate() : java.time.LocalDate.now();
            java.time.LocalTime scheduledTime = lesson.getScheduledTime() != null ? lesson.getScheduledTime() : java.time.LocalTime.MIDNIGHT;
            statement.setString(1, scheduledDate.toString());
            statement.setString(2, scheduledTime.format(TIME_FORMAT));
            statement.setInt(3, lesson.getDurationMinutes() > 0 ? lesson.getDurationMinutes() : 60);
            statement.setString(4, lesson.getStatus() != null ? lesson.getStatus() : "pending");
            statement.setString(5, lesson.getPaymentStatus() != null ? lesson.getPaymentStatus() : "unpaid");
            statement.setBigDecimal(6, lesson.getPrice() != null ? lesson.getPrice() : java.math.BigDecimal.ZERO);
            statement.setString(7, lesson.getCurrency() != null ? lesson.getCurrency() : "EUR");
            statement.setString(8, lesson.getLessonType() != null ? lesson.getLessonType() : "lesson");
            statement.setString(9, lesson.getNotes() != null ? lesson.getNotes() : "");
            statement.setString(10, lesson.getEdtModule() != null ? lesson.getEdtModule() : "");
            statement.setInt(11, Boolean.TRUE.equals(lesson.getEdtCompleted()) ? 1 : 0);
            statement.setString(12, lesson.getCancellationReason() != null ? lesson.getCancellationReason() : "");
            statement.setTimestamp(13, lesson.getCreatedAt() != null ? lesson.getCreatedAt() : new Timestamp(System.currentTimeMillis()));
            statement.setTimestamp(14, lesson.getUpdatedAt() != null ? lesson.getUpdatedAt() : new Timestamp(System.currentTimeMillis()));
            if (lesson.getInstructorId() != null) {
                statement.setLong(15, lesson.getInstructorId());
            } else {
                statement.setNull(15, Types.INTEGER);
            }
            if (lesson.getStudentId() != null) {
                statement.setLong(16, lesson.getStudentId());
            } else {
                statement.setLong(16, 0L);
            }

            statement.executeUpdate();
            try (ResultSet generatedKeys = statement.getGeneratedKeys()) {
                if (generatedKeys.next()) {
                    lesson.setLessonId(generatedKeys.getLong(1));
                }
            }
            if (lesson.getLessonId() == null) {
                throw new SQLException("Booking insert did not return an identity");
            }
            }
            return null;
        });
    }

    @Override
    public Booking getBookingById(long lessonId) {
        String query = "SELECT * FROM \"" + LESSONS_TABLE + "\" WHERE id = ?";
        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(query)) {

            statement.setLong(1, lessonId);
            ResultSet resultSet = statement.executeQuery();

            if (resultSet.next()) {
                return mapResultSetToLesson(resultSet);
            } else {
                System.out.println("No lesson found with ID: " + lessonId);
                return null;
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Booking lookup failed", e);
        }
    }

    @Override
    public List<Booking> getAllBookings() {
        String query = "SELECT * FROM \"" + LESSONS_TABLE + "\"";
        List<Booking> lessons = new ArrayList<>();

        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(query);
             ResultSet resultSet = statement.executeQuery()) {

            while (resultSet.next()) {
                lessons.add(mapResultSetToLesson(resultSet));
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Booking list failed", e);
        }

        return lessons;
    }

    @Override
    public List<Booking> getLessonsByInstructorId(long instructorId) {
        String query = "SELECT * FROM \"" + LESSONS_TABLE + "\" WHERE instructor_id = ?";
        List<Booking> lessons = new ArrayList<>();

        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(query)) {

            statement.setLong(1, instructorId);
            ResultSet resultSet = statement.executeQuery();
            while (resultSet.next()) {
                lessons.add(mapResultSetToLesson(resultSet));
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Instructor booking list failed", e);
        }

        return lessons;
    }

    @Override
    public List<Booking> getLessonsByStudentId(long studentId) {
        String query = "SELECT * FROM \"" + LESSONS_TABLE + "\" WHERE student_id = ?";
        List<Booking> lessons = new ArrayList<>();

        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(query)) {

            statement.setLong(1, studentId);
            ResultSet resultSet = statement.executeQuery();
            while (resultSet.next()) {
                lessons.add(mapResultSetToLesson(resultSet));
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Student booking list failed", e);
        }

        return lessons;
    }

    @Override
    public Booking confirmBooking(Long lessonId) {
        return bookingTransaction(connection -> {
            Booking current = requireBooking(connection, lessonId);
            requireStatus(current, "pending");
            rejectOverlap(connection, current, lessonId);
            try (PreparedStatement statement = connection.prepareStatement(
                    "UPDATE bookings_lesson SET status = 'confirmed', "
                    + "payment_status = CASE WHEN payment_status = 'unpaid' THEN 'awaiting' ELSE payment_status END, "
                    + "updated_at = ?, booking_revision = booking_revision + 1 WHERE id = ? AND status = 'pending'")) {
                statement.setTimestamp(1, new Timestamp(System.currentTimeMillis()));
                statement.setLong(2, lessonId);
                requireChanged(statement);
            }
            return requireBooking(connection, lessonId);
        });
    }

    @Override
    public Booking completeBooking(Booking lesson, Integer edtModuleNumber, String edtNote, Long loggedByInstructorId) {
        return bookingTransaction(connection -> {
            Booking current = requireBooking(connection, lesson.getLessonId());
            requireSnapshot(current, lesson);
            requireStatus(current, "confirmed");
            if (edtModuleNumber != null && (edtModuleNumber < 1 || edtModuleNumber > 12
                    || !"edt".equals(current.getLessonType())
                    || (current.getEdtModule() != null && !current.getEdtModule().isBlank()
                        && !String.format("edt_%02d", edtModuleNumber).equals(current.getEdtModule())))) {
                throw new ConflictException("Invalid EDT module for lesson");
            }
            Timestamp loggedAt = new Timestamp(System.currentTimeMillis());
            String edtModule = edtModuleNumber != null ? String.format("edt_%02d", edtModuleNumber) : current.getEdtModule();
            String query = "UPDATE bookings_lesson SET status = 'completed', edt_module = ?, "
                    + "edt_completed = ?, updated_at = ?, booking_revision = booking_revision + 1 "
                    + "WHERE id = ? AND status = 'confirmed'";
            try (PreparedStatement statement = connection.prepareStatement(query)) {
                statement.setString(1, edtModule != null ? edtModule : "");
                statement.setInt(2, edtModuleNumber != null || Boolean.TRUE.equals(current.getEdtCompleted()) ? 1 : 0);
                statement.setTimestamp(3, loggedAt);
                statement.setLong(4, current.getLessonId());
                requireChanged(statement);
            }

            if (edtModuleNumber != null) {
                EdtProgress progress = new EdtProgress();
                progress.setStudentId(current.getStudentId());
                progress.setModuleNumber(edtModuleNumber);
                progress.setModuleName(edtModule);
                progress.setCompleted(true);
                progress.setLessonId(current.getLessonId());
                progress.setCompletedAt(loggedAt);
                progress.setNote(edtNote);
                if (!java.util.Objects.equals(loggedByInstructorId, current.getInstructorId())) {
                    throw new ConflictException("EDT logger must be the assigned canonical instructor");
                }
                progress.setLoggedByInstructorId(current.getInstructorId());
                progress.setLoggedAt(loggedAt);
                try (PreparedStatement statement = connection.prepareStatement(
                        "SELECT lesson_id FROM bookings_edtprogress WHERE student_id = ? AND module_number = ? AND completed = 1")) {
                    statement.setLong(1, current.getStudentId());
                    statement.setInt(2, edtModuleNumber);
                    try (ResultSet rs = statement.executeQuery()) {
                        if (rs.next()) {
                            throw new ConflictException("EDT module already has completed provenance");
                        }
                    }
                }
                upsertEdtProgress(connection, progress);
            }
            return requireBooking(connection, current.getLessonId());
        });
    }

    @Override
    public Booking updateBooking(Booking lesson) {
        return bookingTransaction(connection -> {
            Booking current = requireBooking(connection, lesson.getLessonId());
            requireSnapshot(current, lesson);
            requireStatus(current, "pending", "confirmed");
            if (!java.util.Objects.equals(current.getEdtModule(), lesson.getEdtModule())
                    || !java.util.Objects.equals(current.getEdtCompleted(), lesson.getEdtCompleted())
                    || !java.util.Objects.equals(current.getLessonType(), lesson.getLessonType())
                    || !java.util.Objects.equals(current.getCancellationReason(), lesson.getCancellationReason())
                    || !java.util.Objects.equals(current.getPaymentStatus(), lesson.getPaymentStatus())
                    || !java.util.Objects.equals(current.getCurrency(), lesson.getCurrency())
                    || lesson.getPrice() == null || current.getPrice().compareTo(lesson.getPrice()) != 0) {
                throw new ConflictException("Generic update may only change notes");
            }
            try (PreparedStatement statement = connection.prepareStatement(
                    "UPDATE bookings_lesson SET notes = ?, updated_at = ?, booking_revision = booking_revision + 1 WHERE id = ?")) {
                statement.setString(1, lesson.getNotes() == null ? current.getNotes() : lesson.getNotes());
                statement.setTimestamp(2, new Timestamp(System.currentTimeMillis()));
                statement.setLong(3, current.getLessonId());
                requireChanged(statement);
            }
            return requireBooking(connection, current.getLessonId());
        });
    }

    @Override
    public Booking rescheduleBooking(Booking expected, LocalDate date, LocalTime time, String reason) {
        if (date == null || time == null || !java.time.LocalDateTime.of(date, time).isAfter(java.time.LocalDateTime.now())) {
            throw new IllegalArgumentException("scheduledDate and scheduledTime must specify a future lesson");
        }
        return bookingTransaction(connection -> {
            Booking current = requireBooking(connection, expected.getLessonId());
            requireSnapshot(current, expected);
            requireStatus(current, "pending", "confirmed");
            if (!java.time.LocalDateTime.of(date, time).isAfter(java.time.LocalDateTime.now())) {
                throw new IllegalArgumentException("Lesson must be scheduled in the future");
            }
            current.setScheduledDate(date);
            current.setScheduledTime(time);
            rejectOverlap(connection, current, current.getLessonId());
            String notes = current.getNotes() == null ? "" : current.getNotes();
            if (reason != null && !reason.isBlank()) {
                notes += (notes.isEmpty() ? "" : "\n") + "Reschedule reason: " + reason.trim();
            }
            try (PreparedStatement statement = connection.prepareStatement(
                    "UPDATE bookings_lesson SET scheduled_date = ?, scheduled_time = ?, notes = ?, updated_at = ?, "
                    + "booking_revision = booking_revision + 1 WHERE id = ?")) {
                statement.setString(1, date.toString());
                statement.setString(2, time.format(TIME_FORMAT));
                statement.setString(3, notes);
                statement.setTimestamp(4, new Timestamp(System.currentTimeMillis()));
                statement.setLong(5, current.getLessonId());
                requireChanged(statement);
            }
            return requireBooking(connection, current.getLessonId());
        });
    }

    @Override
    public Booking cancelBooking(Booking expected, String reason, boolean decline) {
        return bookingTransaction(connection -> {
            Booking current = requireBooking(connection, expected.getLessonId());
            requireSnapshot(current, expected);
            if (decline) {
                requireStatus(current, "pending");
            } else {
                requireStatus(current, "pending", "confirmed");
            }
            if ("paid".equalsIgnoreCase(current.getPaymentStatus())) {
                throw new ConflictException("Initiate a refund before cancelling a paid lesson");
            }
            try (PreparedStatement statement = connection.prepareStatement(
                    "UPDATE bookings_lesson SET status = 'cancelled', cancellation_reason = ?, updated_at = ?, "
                    + "booking_revision = booking_revision + 1 WHERE id = ?")) {
                statement.setString(1, reason == null ? "" : reason.trim());
                statement.setTimestamp(2, new Timestamp(System.currentTimeMillis()));
                statement.setLong(3, current.getLessonId());
                requireChanged(statement);
            }
            return requireBooking(connection, current.getLessonId());
        });
    }

    @FunctionalInterface
    private interface BookingWrite<T> {
        T run(Connection connection) throws SQLException;
    }

    private <T> T bookingTransaction(BookingWrite<T> write) {
        // Acquire SQLite's writer reservation before reading: validation and writes cannot race.
        try (Connection connection = connect(); var transaction = connection.createStatement()) {
            transaction.execute("BEGIN IMMEDIATE");
            try {
                T result = write.run(connection);
                transaction.execute("COMMIT");
                return result;
            } catch (SQLException | RuntimeException error) {
                try {
                    transaction.execute("ROLLBACK");
                } catch (SQLException rollbackError) {
                    error.addSuppressed(rollbackError);
                }
                throw error;
            }
        } catch (SQLException error) {
            throw new IllegalStateException("Booking transaction failed", error);
        }
    }

    private Booking requireBooking(Connection connection, long id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT * FROM bookings_lesson WHERE id = ?")) {
            statement.setLong(1, id);
            try (ResultSet rs = statement.executeQuery()) {
                if (!rs.next()) {
                    throw new ResourceNotFoundException("Lesson not found");
                }
                return mapResultSetToLesson(rs);
            }
        }
    }

    private void requireStatus(Booking lesson, String... allowed) {
        if (!java.util.Arrays.asList(allowed).contains(lesson.getStatus())) {
            throw new ConflictException("Lesson state does not permit this action");
        }
    }

    private void requireSnapshot(Booking current, Booking expected) {
        if (current.getRevision() != expected.getRevision()
                || !java.util.Objects.equals(current.getStatus(), expected.getStatus())
                || !java.util.Objects.equals(current.getStudentId(), expected.getStudentId())
                || !java.util.Objects.equals(current.getInstructorId(), expected.getInstructorId())
                || !java.util.Objects.equals(current.getScheduledDate(), expected.getScheduledDate())
                || !java.util.Objects.equals(current.getScheduledTime(), expected.getScheduledTime())
                || current.getDurationMinutes() != expected.getDurationMinutes()) {
            throw new ConflictException("Lesson changed; reload before retrying");
        }
    }

    private void requireChanged(PreparedStatement statement) throws SQLException {
        if (statement.executeUpdate() != 1) {
            throw new ConflictException("Lesson changed; reload before retrying");
        }
    }

    private void rejectOverlap(Connection connection, Booking candidate, Long ignoredId) throws SQLException {
        if (!java.util.Set.of("pending", "confirmed").contains(candidate.getStatus() == null ? "pending" : candidate.getStatus())) {
            return;
        }
        java.time.LocalDateTime start = java.time.LocalDateTime.of(candidate.getScheduledDate(), candidate.getScheduledTime());
        java.time.LocalDateTime end = start.plusMinutes(candidate.getDurationMinutes() > 0 ? candidate.getDurationMinutes() : 60);
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT * FROM bookings_lesson WHERE instructor_id = ? AND status IN ('pending', 'confirmed')")) {
            statement.setObject(1, candidate.getInstructorId());
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    Booking other = mapResultSetToLesson(rs);
                    if (java.util.Objects.equals(ignoredId, other.getLessonId())) {
                        continue;
                    }
                    java.time.LocalDateTime otherStart = java.time.LocalDateTime.of(other.getScheduledDate(), other.getScheduledTime());
                    if (start.isBefore(otherStart.plusMinutes(other.getDurationMinutes())) && otherStart.isBefore(end)) {
                        throw new ConflictException("Instructor already has an overlapping lesson");
                    }
                }
            }
        }
    }

    private Booking mapResultSetToLesson(ResultSet rs) throws SQLException {
        Booking lesson = new Booking();
        lesson.setLessonId(rs.getLong("id"));
        lesson.setScheduledDate(readLocalDate(rs, "scheduled_date"));
        lesson.setScheduledTime(readLocalTime(rs, "scheduled_time"));
        lesson.setDurationMinutes(rs.getInt("duration_minutes"));
        lesson.setStatus(rs.getString("status"));
        lesson.setPaymentStatus(rs.getString("payment_status"));
        lesson.setPrice(rs.getBigDecimal("price"));
        lesson.setCurrency(rs.getString("currency"));
        lesson.setLessonType(rs.getString("lesson_type"));
        lesson.setNotes(rs.getString("notes"));
        lesson.setEdtModule(rs.getString("edt_module"));
        lesson.setEdtCompleted(rs.getInt("edt_completed") == 1);
        lesson.setCancellationReason(rs.getString("cancellation_reason"));
        lesson.setCreatedAt(rs.getTimestamp("created_at"));
        lesson.setUpdatedAt(rs.getTimestamp("updated_at"));
        lesson.setInstructorId(getNullableLong(rs, "instructor_id"));
        lesson.setStudentId(getNullableLong(rs, "student_id"));
        lesson.setRevision(rs.getLong("booking_revision"));
        return lesson;
    }

    private Long getNullableLong(ResultSet rs, String column) throws SQLException {
        Object value = rs.getObject(column);
        if (value == null) {
            return null;
        }
        if (value instanceof Number number) {
            return number.longValue();
        }
        String text = value.toString().trim();
        if (text.isEmpty()) {
            return null;
        }
        return Long.parseLong(text);
    }

    // =========================================================================
    // Lesson payment state (written only through the trusted /internal/payments API)
    // =========================================================================

    @Override
    public LessonPayment getLessonPayment(long lessonId) {
        try (Connection connection = connect()) {
            return readLessonPayment(connection, lessonId);
        } catch (SQLException e) {
            throw new IllegalStateException("Lesson payment lookup failed", e);
        }
    }

    @Override
    public LessonPayment updateLessonPayment(long lessonId, LessonPayment changes) {
        return bookingTransaction(connection -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "UPDATE bookings_lesson SET payment_status = COALESCE(?, payment_status), "
                    + "stripe_checkout_session_id = COALESCE(?, stripe_checkout_session_id), "
                    + "stripe_payment_intent_id = COALESCE(?, stripe_payment_intent_id), "
                    + "stripe_charge_id = COALESCE(?, stripe_charge_id), "
                    + "stripe_refund_id = COALESCE(?, stripe_refund_id), "
                    + "platform_fee_amount = COALESCE(?, platform_fee_amount), "
                    + "instructor_payout_amount = COALESCE(?, instructor_payout_amount), "
                    + "updated_at = ? WHERE id = ?")) {
                statement.setString(1, changes.paymentStatus());
                statement.setString(2, changes.stripeCheckoutSessionId());
                statement.setString(3, changes.stripePaymentIntentId());
                statement.setString(4, changes.stripeChargeId());
                statement.setString(5, changes.stripeRefundId());
                statement.setBigDecimal(6, changes.platformFeeAmount());
                statement.setBigDecimal(7, changes.instructorPayoutAmount());
                statement.setTimestamp(8, new Timestamp(System.currentTimeMillis()));
                statement.setLong(9, lessonId);
                if (statement.executeUpdate() == 0) {
                    throw new ResourceNotFoundException("Lesson not found");
                }
            }
            return readLessonPayment(connection, lessonId);
        });
    }

    private LessonPayment readLessonPayment(Connection connection, long lessonId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT * FROM bookings_lesson WHERE id = ?")) {
            statement.setLong(1, lessonId);
            try (ResultSet rs = statement.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                return new LessonPayment(rs.getLong("id"), getNullableLong(rs, "student_id"),
                        getNullableLong(rs, "instructor_id"), rs.getString("status"),
                        readLocalDate(rs, "scheduled_date"), readLocalTime(rs, "scheduled_time"),
                        rs.getInt("duration_minutes"), rs.getBigDecimal("price"), rs.getString("currency"),
                        rs.getString("payment_status"), rs.getString("stripe_checkout_session_id"),
                        rs.getString("stripe_payment_intent_id"), rs.getString("stripe_charge_id"),
                        rs.getString("stripe_refund_id"), rs.getBigDecimal("platform_fee_amount"),
                        rs.getBigDecimal("instructor_payout_amount"));
            }
        }
    }

    // =========================================================================
    // InstructorPricingRepository
    // =========================================================================

    @Override
    public InstructorPricing insertPricing(InstructorPricing pricing) {
        String query = "INSERT INTO \"" + PRICING_TABLE + "\" (duration_minutes, price, instructor_id) " +
                "VALUES (?, ?, ?)";

        try (Connection connection = DriverManager.getConnection(dbUrl);
             PreparedStatement statement = connection.prepareStatement(query, PreparedStatement.RETURN_GENERATED_KEYS)) {

            statement.setInt(1, pricing.getDurationMinutes());
            statement.setBigDecimal(2, pricing.getPrice());
            statement.setLong(3, pricing.getInstructorId());

            statement.executeUpdate();
            try (ResultSet generatedKeys = statement.getGeneratedKeys()) {
                if (!generatedKeys.next()) {
                    throw new SQLException("No pricing ID was generated");
                }
                pricing.setId(generatedKeys.getLong(1));
            }
        } catch (SQLException e) {
            if (e instanceof SQLiteException sqlite
                    && sqlite.getResultCode() == SQLiteErrorCode.SQLITE_CONSTRAINT_UNIQUE) {
                throw new ConflictException("A pricing tier already exists for this duration");
            }
            throw new IllegalStateException("Could not insert instructor pricing", e);
        }

        return pricing;
    }

    @Override
    public InstructorPricing getPricingById(long pricingId) {
        String query = "SELECT * FROM \"" + PRICING_TABLE + "\" WHERE id = ?";
        try (Connection connection = DriverManager.getConnection(dbUrl);
             PreparedStatement statement = connection.prepareStatement(query)) {

            statement.setLong(1, pricingId);
            ResultSet rs = statement.executeQuery();
            if (rs.next()) {
                return mapResultSetToPricing(rs);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Could not retrieve instructor pricing", e);
        }
        return null;
    }

    @Override
    public List<InstructorPricing> getPricingByInstructorId(long instructorId) {
        String query = "SELECT * FROM \"" + PRICING_TABLE + "\" WHERE instructor_id = ? ORDER BY duration_minutes";
        List<InstructorPricing> pricingList = new ArrayList<>();

        try (Connection connection = DriverManager.getConnection(dbUrl);
             PreparedStatement statement = connection.prepareStatement(query)) {

            statement.setLong(1, instructorId);
            ResultSet rs = statement.executeQuery();
            while (rs.next()) {
                pricingList.add(mapResultSetToPricing(rs));
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Could not retrieve instructor rates", e);
        }

        return pricingList;
    }

    @Override
    public void deletePricing(long pricingId) {
        String query = "DELETE FROM \"" + PRICING_TABLE + "\" WHERE id = ?";
        try (Connection connection = DriverManager.getConnection(dbUrl);
             PreparedStatement statement = connection.prepareStatement(query)) {

            statement.setLong(1, pricingId);
            if (statement.executeUpdate() == 0) {
                throw new ResourceNotFoundException("Pricing record not found");
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Could not delete instructor pricing", e);
        }
    }

    private InstructorPricing mapResultSetToPricing(ResultSet rs) throws SQLException {
        InstructorPricing pricing = new InstructorPricing();
        pricing.setId(rs.getLong("id"));
        pricing.setDurationMinutes(rs.getInt("duration_minutes"));
        pricing.setPrice(rs.getBigDecimal("price"));
        pricing.setInstructorId(rs.getLong("instructor_id"));
        return pricing;
    }

    // =========================================================================
    // FeedbackRepository
    // =========================================================================

    @Override
    public Feedback insertFeedback(Feedback feedback) {
        String query = "INSERT INTO \"" + FEEDBACK_TABLE + "\" (rating, comment, created_at, author_id, lesson_id) " +
                "VALUES (?, ?, ?, ?, ?)";

        return bookingTransaction(connection -> {
            validateStoredFeedback(connection, feedback.getLessonId(), feedback.getAuthorId(), feedback.getRating());
            try (PreparedStatement duplicate = connection.prepareStatement("SELECT 1 FROM bookings_feedback WHERE lesson_id = ?")) {
                duplicate.setLong(1, feedback.getLessonId());
                try (ResultSet rs = duplicate.executeQuery()) {
                    if (rs.next()) throw new ConflictException("Feedback already exists for this lesson");
                }
            }
            try (PreparedStatement statement = connection.prepareStatement(query, PreparedStatement.RETURN_GENERATED_KEYS)) {
            statement.setInt(1, feedback.getRating());
            statement.setString(2, feedback.getComment() != null ? feedback.getComment() : "");
            statement.setTimestamp(3, new Timestamp(System.currentTimeMillis()));
            statement.setLong(4, feedback.getAuthorId());
            statement.setLong(5, feedback.getLessonId());

            statement.executeUpdate();
            try (ResultSet generatedKeys = statement.getGeneratedKeys()) {
                if (generatedKeys.next()) {
                    feedback.setId(generatedKeys.getLong(1));
                } else {
                    throw new SQLException("Feedback insert did not return an identity");
                }
            }
            }
            return requireFeedback(connection, feedback.getId());
        });
    }

    @Override
    public Feedback updateFeedback(Feedback expected, Integer rating, String comment) {
        return bookingTransaction(connection -> {
            Feedback current = requireFeedback(connection, expected.getId());
            if (!java.util.Objects.equals(current.getAuthorId(), expected.getAuthorId())
                    || !java.util.Objects.equals(current.getLessonId(), expected.getLessonId())) {
                throw new ConflictException("Feedback identity changed; reload before retrying");
            }
            validateStoredFeedback(connection, current.getLessonId(), current.getAuthorId(), rating);
            try (PreparedStatement statement = connection.prepareStatement(
                    "UPDATE bookings_feedback SET rating = ?, comment = ? WHERE id = ? AND lesson_id = ? AND author_id = ?")) {
                statement.setInt(1, rating);
                statement.setString(2, comment == null ? "" : comment);
                statement.setLong(3, current.getId());
                statement.setLong(4, current.getLessonId());
                statement.setLong(5, current.getAuthorId());
                if (statement.executeUpdate() != 1) throw new ConflictException("Feedback changed; reload before retrying");
            }
            return requireFeedback(connection, current.getId());
        });
    }

    private void validateStoredFeedback(Connection connection, long lessonId, long authorId, Integer rating) throws SQLException {
        if (rating == null || rating < 1 || rating > 5) {
            throw new IllegalArgumentException("rating must be between 1 and 5");
        }
        Booking lesson = requireBooking(connection, lessonId);
        requireStatus(lesson, "completed");
        if (!java.util.Objects.equals(lesson.getStudentId(), authorId)) {
            throw new ConflictException("Only the lesson learner may submit feedback");
        }
    }

    private Feedback requireFeedback(Connection connection, long id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT * FROM bookings_feedback WHERE id = ?")) {
            statement.setLong(1, id);
            try (ResultSet rs = statement.executeQuery()) {
                if (!rs.next()) throw new ResourceNotFoundException("Feedback not found");
                return mapResultSetToFeedback(rs);
            }
        }
    }

    @Override
    public Feedback getFeedbackById(long feedbackId) {
        String query = "SELECT * FROM \"" + FEEDBACK_TABLE + "\" WHERE id = ?";
        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(query)) {

            statement.setLong(1, feedbackId);
            ResultSet rs = statement.executeQuery();
            if (rs.next()) {
                return mapResultSetToFeedback(rs);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Feedback lookup failed", e);
        }
        return null;
    }

    @Override
    public Feedback getFeedbackByLessonId(long lessonId) {
        String query = "SELECT * FROM \"" + FEEDBACK_TABLE + "\" WHERE lesson_id = ?";
        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(query)) {

            statement.setLong(1, lessonId);
            ResultSet rs = statement.executeQuery();
            if (rs.next()) {
                return mapResultSetToFeedback(rs);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Lesson feedback lookup failed", e);
        }
        return null;
    }

    @Override
    public List<Feedback> getFeedbackByInstructorId(long instructorId) {
        String query = "SELECT f.* FROM \"" + FEEDBACK_TABLE + "\" f " +
                "JOIN \"" + LESSONS_TABLE + "\" l ON f.lesson_id = l.id " +
                "WHERE l.instructor_id = ?";
        List<Feedback> feedbackList = new ArrayList<>();

        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(query)) {

            statement.setLong(1, instructorId);
            ResultSet rs = statement.executeQuery();
            while (rs.next()) {
                feedbackList.add(mapResultSetToFeedback(rs));
            }
        } catch (SQLException e) {
            throw new IllegalStateException("Instructor feedback lookup failed", e);
        }

        return feedbackList;
    }

    private Feedback mapResultSetToFeedback(ResultSet rs) throws SQLException {
        Feedback feedback = new Feedback();
        feedback.setId(rs.getLong("id"));
        feedback.setRating(rs.getInt("rating"));
        feedback.setComment(rs.getString("comment"));
        feedback.setCreatedAt(rs.getTimestamp("created_at"));
        feedback.setAuthorId(rs.getLong("author_id"));
        feedback.setLessonId(rs.getLong("lesson_id"));
        return feedback;
    }

    public void closeConnection(Connection connection) {
        try {
            if (connection != null && !connection.isClosed()) {
                connection.close();
            }
        } catch (SQLException e) {
            System.err.println("Error closing connection: " + e.getMessage());
        }
    }

    // =========================================================================
    // EdtProgressRepository
    // =========================================================================

    @Override
    public EdtProgress insertEdtProgress(EdtProgress progress) {
        String query = "INSERT INTO \"" + EDT_PROGRESS_TABLE + "\" " +
                "(student_id, module_number, module_name, completed, lesson_id, completed_at, " +
                "note, logged_by_instructor_id, logged_at) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) " +
                "ON CONFLICT(student_id, module_number) DO UPDATE SET " +
                "module_name = excluded.module_name, completed = excluded.completed, " +
                "lesson_id = excluded.lesson_id, completed_at = excluded.completed_at, " +
                "note = excluded.note, logged_by_instructor_id = excluded.logged_by_instructor_id, " +
                "logged_at = excluded.logged_at";

        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(query, PreparedStatement.RETURN_GENERATED_KEYS)) {

            bindEdtProgress(statement, progress);

            statement.executeUpdate();
            try (ResultSet generatedKeys = statement.getGeneratedKeys()) {
                if (generatedKeys.next()) {
                    progress.setId(generatedKeys.getLong(1));
                }
            }
        } catch (SQLException e) {
            System.err.println("Error inserting EDT progress: " + e.getMessage());
        }

        return progress;
    }

    @Override
    public EdtProgress getEdtProgressById(long id) {
        String query = "SELECT * FROM \"" + EDT_PROGRESS_TABLE + "\" WHERE id = ?";
        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(query)) {

            statement.setLong(1, id);
            ResultSet rs = statement.executeQuery();
            if (rs.next()) return mapResultSetToEdtProgress(rs);
        } catch (SQLException e) {
            System.err.println("Error retrieving EDT progress: " + e.getMessage());
        }
        return null;
    }

    @Override
    public List<EdtProgress> getEdtProgressByStudentId(long studentId) {
        String query = "SELECT * FROM \"" + EDT_PROGRESS_TABLE + "\" WHERE student_id = ? ORDER BY module_number";
        List<EdtProgress> list = new ArrayList<>();

        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(query)) {

            statement.setLong(1, studentId);
            ResultSet rs = statement.executeQuery();
            while (rs.next()) list.add(mapResultSetToEdtProgress(rs));
        } catch (SQLException e) {
            System.err.println("Error retrieving EDT progress for student: " + e.getMessage());
        }

        return list;
    }

    @Override
    public EdtProgress getEdtProgressByStudentAndModule(long studentId, int moduleNumber) {
        String query = "SELECT * FROM \"" + EDT_PROGRESS_TABLE + "\" WHERE student_id = ? AND module_number = ?";
        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(query)) {

            statement.setLong(1, studentId);
            statement.setInt(2, moduleNumber);
            ResultSet rs = statement.executeQuery();
            if (rs.next()) return mapResultSetToEdtProgress(rs);
        } catch (SQLException e) {
            System.err.println("Error retrieving EDT progress by module: " + e.getMessage());
        }
        return null;
    }

    @Override
    public EdtProgress markModuleCompleted(long studentId, int moduleNumber, long lessonId,
                                           String note, Long loggedByInstructorId) {
        Timestamp loggedAt = new Timestamp(System.currentTimeMillis());
        EdtProgress progress = new EdtProgress();
        progress.setStudentId(studentId);
        progress.setModuleNumber(moduleNumber);
        progress.setModuleName(String.format("edt_%02d", moduleNumber));
        progress.setCompleted(true);
        progress.setLessonId(lessonId);
        progress.setCompletedAt(loggedAt);
        progress.setNote(note);
        progress.setLoggedByInstructorId(loggedByInstructorId);
        progress.setLoggedAt(loggedAt);

        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(edtProgressUpsertQuery())) {
            bindEdtProgress(statement, progress);
            statement.executeUpdate();
        } catch (SQLException e) {
            System.err.println("Error marking EDT module completed: " + e.getMessage());
        }

        return getEdtProgressByStudentAndModule(studentId, moduleNumber);
    }

    @Override
    public List<EdtProgress> getAllEdtProgress() {
        String query = "SELECT * FROM \"" + EDT_PROGRESS_TABLE + "\" ORDER BY student_id, module_number";
        List<EdtProgress> list = new ArrayList<>();

        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(query);
             ResultSet rs = statement.executeQuery()) {

            while (rs.next()) list.add(mapResultSetToEdtProgress(rs));
        } catch (SQLException e) {
            System.err.println("Error retrieving all EDT progress: " + e.getMessage());
        }

        return list;
    }

    private EdtProgress mapResultSetToEdtProgress(ResultSet rs) throws SQLException {
        EdtProgress p = new EdtProgress();
        p.setId(rs.getLong("id"));
        p.setStudentId(rs.getLong("student_id"));
        p.setModuleNumber(rs.getInt("module_number"));
        p.setModuleName(rs.getString("module_name"));
        p.setCompleted(rs.getInt("completed") == 1);
        p.setLessonId(rs.getObject("lesson_id", Long.class));
        p.setCompletedAt(rs.getTimestamp("completed_at"));
        p.setNote(rs.getString("note"));
        p.setLoggedByInstructorId(rs.getObject("logged_by_instructor_id", Long.class));
        p.setLoggedAt(rs.getTimestamp("logged_at"));
        return p;
    }

    private String edtProgressUpsertQuery() {
        return "INSERT INTO \"" + EDT_PROGRESS_TABLE + "\" " +
                "(student_id, module_number, module_name, completed, lesson_id, completed_at, " +
                "note, logged_by_instructor_id, logged_at) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) " +
                "ON CONFLICT(student_id, module_number) DO UPDATE SET " +
                "module_name = excluded.module_name, completed = excluded.completed, " +
                "lesson_id = excluded.lesson_id, completed_at = excluded.completed_at, " +
                "note = excluded.note, logged_by_instructor_id = excluded.logged_by_instructor_id, " +
                "logged_at = excluded.logged_at";
    }

    private void upsertEdtProgress(Connection connection, EdtProgress progress) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(edtProgressUpsertQuery())) {
            bindEdtProgress(statement, progress);
            statement.executeUpdate();
        }
    }

    private void bindEdtProgress(PreparedStatement statement, EdtProgress progress) throws SQLException {
        statement.setLong(1, progress.getStudentId());
        statement.setInt(2, progress.getModuleNumber());
        statement.setString(3, progress.getModuleName() != null ? progress.getModuleName() : "");
        statement.setInt(4, Boolean.TRUE.equals(progress.getCompleted()) ? 1 : 0);
        statement.setObject(5, progress.getLessonId());
        statement.setTimestamp(6, progress.getCompletedAt());
        statement.setString(7, progress.getNote() != null ? progress.getNote() : "");
        statement.setObject(8, progress.getLoggedByInstructorId());
        statement.setTimestamp(9, progress.getLoggedAt());
    }
}
