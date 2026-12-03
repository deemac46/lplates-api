package com.dmc.lplates.service;

import java.util.List;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.dmc.lplates.database.repository.BookingRepository;
import com.dmc.lplates.inbound.models.Booking;
import com.dmc.lplates.inbound.models.Instructor;
import com.dmc.lplates.inbound.models.User;
import com.dmc.lplates.database.repository.InstructorRepository;
import com.dmc.lplates.database.repository.UserRepository;

@Service
public class BookingServiceImpl implements BookingService {

    private final BookingRepository bookingRepository;
    private final UserRepository users;
    private final InstructorRepository instructors;

    public BookingServiceImpl(@Autowired BookingRepository bookingRepository,
                              UserRepository users, InstructorRepository instructors) {
        this.bookingRepository = bookingRepository;
        this.users = users;
        this.instructors = instructors;
    }

    @Override
    public Booking createBooking(Booking lesson) {
        withContacts(lesson);
        bookingRepository.insertRecord(lesson);
        return bookingRepository.getBookingById(lesson.getLessonId());
    }

    @Override
    public Booking updateBooking(Booking lesson) {
        return bookingRepository.updateBooking(lesson);
    }

    @Override
    public Booking getBookingDetailsById(Long lessonId) {
        return bookingRepository.getBookingById(lessonId);
    }

    @Override
    public List<Booking> getAllBookings() {
        return bookingRepository.getAllBookings();
    }

    @Override
    public List<Booking> getAllPendingBookings() {
        return bookingRepository.getAllBookings().stream()
                .filter(lesson -> "pending".equalsIgnoreCase(lesson.getStatus()))
                .toList();
    }

    @Override
    public List<Booking> getLessonsByInstructorId(long instructorId) {
        return bookingRepository.getLessonsByInstructorId(instructorId);
    }

    @Override
    public List<Booking> getLessonsByStudentId(long studentId) {
        return bookingRepository.getLessonsByStudentId(studentId);
    }

    @Override
    public Booking confirmBooking(Long lessonId) {
        return bookingRepository.confirmBooking(lessonId);
    }

    @Override
    public Booking completeBooking(Booking lesson, Integer edtModuleNumber, String edtNote, Long loggedByInstructorId) {
        return bookingRepository.completeBooking(lesson, edtModuleNumber, edtNote, loggedByInstructorId);
    }

    // Only call after endpoint authorization; inactive/archived identities remain valid history.
    public Booking withContacts(Booking lesson) {
        User student = lesson.getStudentId() == null ? null : users.findById(lesson.getStudentId());
        Instructor instructor = lesson.getInstructorId() == null ? null
                : instructors.getInstructorById(lesson.getInstructorId());
        User instructorUser = instructor == null || instructor.getUserId() == null ? null
                : users.findById(instructor.getUserId());
        if (student == null || instructor == null || instructorUser == null) {
            throw new ResourceNotFoundException("Referenced canonical API booking identity not found");
        }
        lesson.setStudent(new Booking.StudentContact(student.getId(), student.getFirstName(),
                student.getLastName(), student.getEmail()));
        lesson.setInstructorName((text(instructor.getFirstName()) + " " + text(instructor.getLastName())).trim());
        lesson.setInstructorEmail(instructor.getEmail() == null || instructor.getEmail().isBlank()
                ? text(instructorUser.getEmail()) : instructor.getEmail());
        lesson.setInstructorPhone(text(instructor.getPhoneNumber()));
        return lesson;
    }

    private String text(String value) {
        return value == null ? "" : value;
    }

    public List<Booking> withContacts(List<Booking> lessons) {
        return lessons.stream().map(this::withContacts).toList();
    }

    public Booking rescheduleBooking(Booking expected, java.time.LocalDate date,
                                     java.time.LocalTime time, String reason) {
        return bookingRepository.rescheduleBooking(expected, date, time, reason);
    }

    public Booking cancelBooking(Booking expected, String reason, boolean decline) {
        return bookingRepository.cancelBooking(expected, reason, decline);
    }
}
