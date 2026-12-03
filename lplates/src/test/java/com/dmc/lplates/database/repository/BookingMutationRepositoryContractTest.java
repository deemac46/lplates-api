package com.dmc.lplates.database.repository;

import static org.junit.jupiter.api.Assertions.*;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.dmc.lplates.inbound.models.Booking;
import com.dmc.lplates.inbound.models.Feedback;
import com.dmc.lplates.service.ConflictException;
import com.dmc.lplates.service.ResourceNotFoundException;

class BookingMutationRepositoryContractTest {
    private Path database;
    private String url;
    private BookingRepositoryHandler repository;

    @BeforeEach
    void database() throws Exception {
        Path directory = Path.of("target", "booking-contract-data");
        Files.createDirectories(directory);
        database = directory.resolve(UUID.randomUUID() + ".db");
        url = "jdbc:sqlite:" + database.toAbsolutePath();
        repository = new BookingRepositoryHandler(url);
        repository.migrateSchema();
    }

    @AfterEach
    void cleanup() throws Exception {
        Files.deleteIfExists(database);
    }

    @Test
    void feedbackSqlFailuresAreExplicitAndEditsRollBackWithoutChangingIdentity() throws Exception {
        Booking lesson = booking(10);
        lesson.setStatus("completed");
        repository.insertRecord(lesson);
        Feedback original = repository.insertFeedback(feedback(lesson));
        sql("CREATE TRIGGER fail_review AFTER UPDATE ON bookings_feedback BEGIN SELECT RAISE(ABORT, 'reject'); END");
        assertThrows(IllegalStateException.class, () -> repository.updateFeedback(original, 5, "rejected"));
        Feedback unchanged = repository.getFeedbackById(original.getId());
        assertEquals(4, unchanged.getRating());
        assertEquals("Original", unchanged.getComment());
        sql("DROP TRIGGER fail_review");
        Feedback updated = repository.updateFeedback(original, 5, "accepted");
        assertEquals(original.getCreatedAt(), updated.getCreatedAt());
        assertEquals(original.getAuthorId(), updated.getAuthorId());
        assertEquals(original.getLessonId(), updated.getLessonId());
        sql("DROP TABLE bookings_feedback");
        assertThrows(IllegalStateException.class, () -> repository.insertFeedback(feedback(lesson)));
        assertThrows(IllegalStateException.class, () -> repository.getFeedbackById(original.getId()));
        assertThrows(IllegalStateException.class, () -> repository.getFeedbackByLessonId(lesson.getLessonId()));
        assertThrows(IllegalStateException.class, () -> repository.getFeedbackByInstructorId(42));
        assertThrows(IllegalStateException.class, () -> repository.updateFeedback(original, 5, "rejected"));
    }

    @Test
    void feedbackInsertRacesHaveOneWinnerAndEditRechecksCompletedLessonAndImmutableIds() throws Exception {
        Booking lesson = booking(10);
        lesson.setStatus("completed");
        repository.insertRecord(lesson);
        race(() -> { repository.insertFeedback(feedback(lesson)); return true; },
             () -> { repository.insertFeedback(feedback(lesson)); return true; });
        Feedback original = repository.getFeedbackByLessonId(lesson.getLessonId());
        original.setAuthorId(100L);
        assertThrows(ConflictException.class, () -> repository.updateFeedback(original, 5, "forged"));
        Feedback fresh = repository.getFeedbackByLessonId(lesson.getLessonId());
        sql("UPDATE bookings_lesson SET status = 'pending'");
        assertThrows(ConflictException.class, () -> repository.updateFeedback(fresh, 5, "stale"));
        assertEquals(4, repository.getFeedbackById(fresh.getId()).getRating());
        assertNull(repository.getFeedbackByLessonId(999999));
        Feedback missing = new Feedback();
        missing.setId(999999L);
        assertThrows(ResourceNotFoundException.class, () -> repository.updateFeedback(missing, 5, ""));
    }

    private Feedback feedback(Booking lesson) {
        Feedback feedback = new Feedback();
        feedback.setLessonId(lesson.getLessonId());
        feedback.setAuthorId(lesson.getStudentId());
        feedback.setRating(4);
        feedback.setComment("Original");
        return feedback;
    }

    @Test
    void missingSchemaIsNeverReportedAsNotFoundEmptyOrSuccessfulMutation() throws Exception {
        Booking lesson = booking(10);
        sql("DROP TABLE bookings_lesson");
        assertThrows(IllegalStateException.class, () -> repository.insertRecord(lesson));
        assertThrows(IllegalStateException.class, () -> repository.getBookingById(1));
        assertThrows(IllegalStateException.class, repository::getAllBookings);
        assertThrows(IllegalStateException.class, () -> repository.getLessonsByStudentId(99));
        assertThrows(IllegalStateException.class, () -> repository.getLessonsByInstructorId(42));
        assertThrows(IllegalStateException.class, () -> repository.confirmBooking(1L));
        lesson.setLessonId(1L);
        assertThrows(IllegalStateException.class, () -> repository.updateBooking(lesson));
        assertThrows(IllegalStateException.class, () -> repository.completeBooking(lesson, null, null, 42L));
        assertThrows(IllegalStateException.class, () -> repository.cancelBooking(lesson, null, false));
        assertThrows(IllegalStateException.class, () -> repository.rescheduleBooking(
                lesson, lesson.getScheduledDate(), LocalTime.NOON, null));
    }

    @Test
    void unavailableConnectionFailsExplicitlyAndRealMissingRowsStayDistinct() {
        BookingRepositoryHandler broken = new BookingRepositoryHandler("jdbc:sqlite:target\\missing-" + UUID.randomUUID() + "\\db");
        assertThrows(IllegalStateException.class, broken::connect);
        assertNull(repository.getBookingById(99999));
        assertTrue(repository.getAllBookings().isEmpty());
        assertThrows(ResourceNotFoundException.class, () -> repository.confirmBooking(99999L));
        Booking missing = booking(10);
        missing.setLessonId(99999L);
        assertThrows(ResourceNotFoundException.class, () -> repository.cancelBooking(missing, null, false));
    }

    @Test
    void confirmationPreservesEveryPaymentStateExceptUnpaidAndRejectsDuplicates() throws Exception {
        int hour = 1;
        for (String state : new String[]{"unpaid", "paid", "awaiting", "refund_pending", "refunded", "failed"}) {
            Booking lesson = booking(hour++);
            lesson.setPaymentStatus(state);
            repository.insertRecord(lesson);
            Booking confirmed = repository.confirmBooking(lesson.getLessonId());
            assertEquals("confirmed", confirmed.getStatus());
            assertEquals("unpaid".equals(state) ? "awaiting" : state, confirmed.getPaymentStatus());
            assertThrows(ConflictException.class, () -> repository.confirmBooking(lesson.getLessonId()));
        }
    }

    @Test
    void failedInsertAndCompletionRollBackAllChangesAndReleaseWriterLock() throws Exception {
        sql("CREATE TRIGGER reject_insert BEFORE INSERT ON bookings_lesson BEGIN SELECT RAISE(ABORT, 'reject'); END");
        assertThrows(IllegalStateException.class, () -> repository.insertRecord(booking(10)));
        assertTrue(repository.getAllBookings().isEmpty());
        sql("DROP TRIGGER reject_insert");
        Booking lesson = booking(10);
        lesson.setStatus("confirmed");
        lesson.setLessonType("edt");
        repository.insertRecord(lesson);
        sql("DROP TABLE bookings_edtprogress");
        assertThrows(IllegalStateException.class, () -> repository.completeBooking(lesson, 3, "note", 42L));
        Booking unchanged = repository.getBookingById(lesson.getLessonId());
        assertEquals("confirmed", unchanged.getStatus());
        assertFalse(unchanged.getEdtCompleted());
        assertEquals(0, unchanged.getRevision());
        assertEquals("confirmed", repository.updateBooking(unchanged).getStatus());
    }

    @Test
    void updateSqlFailuresRollBackEveryMutationAndLeaveNoWriterLock() throws Exception {
        Booking lesson = booking(10);
        repository.insertRecord(lesson);
        sql("CREATE TRIGGER fail_update AFTER UPDATE ON bookings_lesson BEGIN SELECT RAISE(ABORT, 'reject'); END");
        assertThrows(IllegalStateException.class, () -> repository.confirmBooking(lesson.getLessonId()));
        assertThrows(IllegalStateException.class, () -> repository.cancelBooking(lesson, null, false));
        assertThrows(IllegalStateException.class, () -> repository.cancelBooking(lesson, null, true));
        assertThrows(IllegalStateException.class, () -> repository.rescheduleBooking(
                lesson, lesson.getScheduledDate(), LocalTime.NOON, "rejected"));
        lesson.setNotes("rejected");
        assertThrows(IllegalStateException.class, () -> repository.updateBooking(lesson));
        Booking unchanged = repository.getBookingById(lesson.getLessonId());
        assertEquals("pending", unchanged.getStatus());
        assertEquals(LocalTime.of(10, 0), unchanged.getScheduledTime());
        assertEquals("", unchanged.getNotes());
        assertEquals(0, unchanged.getRevision());
        sql("DROP TRIGGER fail_update");
        assertEquals("confirmed", repository.confirmBooking(lesson.getLessonId()).getStatus());
    }

    @Test
    void completedModuleProvenanceCannotBeReassignedOrCompletedTwice() {
        Booking first = booking(10);
        first.setStatus("confirmed");
        first.setLessonType("edt");
        repository.insertRecord(first);
        Booking completed = repository.completeBooking(first, 3, "original", 42L);
        assertThrows(ConflictException.class, () -> repository.completeBooking(completed, 3, "overwrite", 42L));
        Booking second = booking(12);
        second.setStatus("confirmed");
        second.setLessonType("edt");
        repository.insertRecord(second);
        assertThrows(ConflictException.class, () -> repository.completeBooking(second, 3, "overwrite", 42L));
        assertEquals("confirmed", repository.getBookingById(second.getLessonId()).getStatus());
        var progress = repository.getEdtProgressByStudentAndModule(99, 3);
        assertEquals(first.getLessonId(), progress.getLessonId());
        assertEquals("original", progress.getNote());
        assertEquals(42L, progress.getLoggedByInstructorId());
    }

    @Test
    void staleSnapshotsAndUnsafeGenericUpdatesCannotOverwriteLifecycleOrSchedule() {
        Booking lesson = booking(10);
        repository.insertRecord(lesson);
        Booking stale = repository.getBookingById(lesson.getLessonId());
        Booking moved = repository.rescheduleBooking(lesson, lesson.getScheduledDate(), LocalTime.of(12, 0), "traffic");
        assertEquals("Reschedule reason: traffic", moved.getNotes());
        assertThrows(ConflictException.class, () -> repository.cancelBooking(stale, "stale", false));
        assertThrows(ConflictException.class, () -> repository.updateBooking(stale));
        assertThrows(ConflictException.class, () -> repository.rescheduleBooking(stale, stale.getScheduledDate(), LocalTime.of(13, 0), null));
        moved.setStatus("completed");
        assertThrows(ConflictException.class, () -> repository.updateBooking(moved));
        Booking fresh = repository.getBookingById(lesson.getLessonId());
        fresh.setEdtCompleted(true);
        assertThrows(ConflictException.class, () -> repository.updateBooking(fresh));
        assertEquals(LocalTime.NOON, repository.getBookingById(lesson.getLessonId()).getScheduledTime());
    }

    @Test
    void paidBridgeWriteIsReadInsideCancellationTransactionWithoutErasingPayment() throws Exception {
        Booking lesson = booking(10);
        repository.insertRecord(lesson);
        sql("UPDATE bookings_lesson SET payment_status = 'paid'");
        assertThrows(ConflictException.class, () -> repository.cancelBooking(lesson, "unsafe", false));
        assertThrows(ConflictException.class, () -> repository.cancelBooking(lesson, "unsafe", true));
        sql("UPDATE bookings_lesson SET payment_status = 'refund_pending'");
        Booking cancelled = repository.cancelBooking(lesson, "refund initiated", false);
        assertEquals("cancelled", cancelled.getStatus());
        assertEquals("refund_pending", cancelled.getPaymentStatus());
        assertThrows(ConflictException.class, () -> repository.updateBooking(cancelled));
        assertThrows(ConflictException.class, () -> repository.confirmBooking(cancelled.getLessonId()));
    }

    @Test
    void fractionalIsoTimesAreNotTruncatedIntoOverlappingReservations() {
        Booking first = booking(10);
        first.setScheduledTime(LocalTime.of(10, 0, 0, 500_000_000));
        repository.insertRecord(first);
        assertEquals(first.getScheduledTime(), repository.getBookingById(first.getLessonId()).getScheduledTime());
        Booking overlapping = booking(11);
        overlapping.setScheduledTime(LocalTime.of(11, 0, 0, 400_000_000));
        assertThrows(ConflictException.class, () -> repository.insertRecord(overlapping));
        overlapping.setScheduledTime(LocalTime.of(11, 0, 0, 500_000_000));
        repository.insertRecord(overlapping);
        assertEquals(2, repository.getAllBookings().size());
    }

    @Test
    void concurrentOverlappingInsertsHaveExactlyOneWinner() throws Exception {
        race(() -> { repository.insertRecord(booking(10)); return true; },
             () -> { repository.insertRecord(booking(10)); return true; });
        assertEquals(1, repository.getAllBookings().size());
    }

    @Test
    void concurrentConfirmationAndCompletionHaveExactlyOneWinner() throws Exception {
        Booking lesson = booking(10);
        repository.insertRecord(lesson);
        race(() -> { repository.confirmBooking(lesson.getLessonId()); return true; },
             () -> { repository.confirmBooking(lesson.getLessonId()); return true; });
        Booking confirmed = repository.getBookingById(lesson.getLessonId());
        race(() -> { repository.completeBooking(confirmed, null, null, 42L); return true; },
             () -> { repository.completeBooking(confirmed, null, null, 42L); return true; });
        assertEquals("completed", repository.getBookingById(lesson.getLessonId()).getStatus());
    }

    @Test
    void concurrentEdtCompletionCannotReassignModuleProvenance() throws Exception {
        Booking first = booking(10);
        Booking second = booking(12);
        for (Booking lesson : new Booking[]{first, second}) {
            lesson.setStatus("confirmed");
            lesson.setLessonType("edt");
            repository.insertRecord(lesson);
        }
        race(() -> { repository.completeBooking(first, 3, "first", 42L); return true; },
             () -> { repository.completeBooking(second, 3, "second", 42L); return true; });
        var lessons = repository.getAllBookings();
        assertEquals(1, lessons.stream().filter(lesson -> "completed".equals(lesson.getStatus())).count());
        assertEquals(1, lessons.stream().filter(lesson -> "confirmed".equals(lesson.getStatus())).count());
        Booking completed = lessons.stream().filter(lesson -> "completed".equals(lesson.getStatus())).findFirst().orElseThrow();
        assertEquals(completed.getLessonId(), repository.getEdtProgressByStudentAndModule(99, 3).getLessonId());
    }

    @Test
    void concurrentReschedulesCannotReserveTheSameSlot() throws Exception {
        Booking first = booking(10);
        Booking second = booking(12);
        repository.insertRecord(first);
        repository.insertRecord(second);
        race(() -> { repository.rescheduleBooking(first, first.getScheduledDate(), LocalTime.of(15, 0), null); return true; },
             () -> { repository.rescheduleBooking(second, second.getScheduledDate(), LocalTime.of(15, 0), null); return true; });
        assertEquals(1, repository.getAllBookings().stream()
                .filter(lesson -> lesson.getScheduledTime().equals(LocalTime.of(15, 0))).count());
    }

    private void race(Callable<Boolean> first, Callable<Boolean> second) throws Exception {
        var executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            var one = executor.submit(racer(first, ready, start));
            var two = executor.submit(racer(second, ready, start));
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();
            assertNotEquals(one.get(15, TimeUnit.SECONDS), two.get(15, TimeUnit.SECONDS));
        } finally {
            start.countDown();
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    private Callable<Boolean> racer(Callable<Boolean> operation, CountDownLatch ready, CountDownLatch start) {
        return () -> {
            ready.countDown();
            assertTrue(start.await(5, TimeUnit.SECONDS));
            try {
                return operation.call();
            } catch (ConflictException expected) {
                return false;
            }
        };
    }

    private Booking booking(int hour) {
        Booking lesson = new Booking();
        lesson.setStudentId(99L);
        lesson.setInstructorId(42L);
        lesson.setScheduledDate(LocalDate.now().plusDays(10));
        lesson.setScheduledTime(LocalTime.of(hour, 0));
        lesson.setDurationMinutes(60);
        lesson.setStatus("pending");
        lesson.setPaymentStatus("unpaid");
        lesson.setPrice(new BigDecimal("55.00"));
        lesson.setCurrency("EUR");
        lesson.setLessonType("lesson");
        lesson.setEdtModule("");
        lesson.setEdtCompleted(false);
        lesson.setNotes("");
        lesson.setCancellationReason("");
        return lesson;
    }

    private void sql(String sql) throws Exception {
        try (Connection connection = DriverManager.getConnection(url);
             Statement statement = connection.createStatement()) {
            statement.executeUpdate(sql);
        }
    }
}
