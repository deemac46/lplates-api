package com.dmc.lplates.database.repository;

import java.util.List;

import com.dmc.lplates.inbound.dtos.LessonPayment;
import com.dmc.lplates.inbound.models.Booking;

public interface BookingRepository {

    void insertRecord(Booking lesson);
    Booking getBookingById(long lessonId);
    List<Booking> getAllBookings();
    List<Booking> getLessonsByInstructorId(long instructorId);
    List<Booking> getLessonsByStudentId(long studentId);
    Booking confirmBooking(Long lessonId);
    Booking completeBooking(Booking lesson, Integer edtModuleNumber, String edtNote, Long loggedByInstructorId);
    Booking updateBooking(Booking lesson);
    Booking rescheduleBooking(Booking expected, java.time.LocalDate date, java.time.LocalTime time, String reason);
    Booking cancelBooking(Booking expected, String reason, boolean decline);


    /** Payment state of a lesson, or null if the lesson does not exist. */
    LessonPayment getLessonPayment(long lessonId);

    /** Applies the non-null payment fields of {@code changes} in one transaction. */
    LessonPayment updateLessonPayment(long lessonId, LessonPayment changes);
}
