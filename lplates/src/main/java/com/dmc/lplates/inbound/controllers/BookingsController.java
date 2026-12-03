package com.dmc.lplates.inbound.controllers;

import com.dmc.lplates.inbound.models.Booking;
import com.dmc.lplates.inbound.dtos.CompleteLessonRequest;
import com.dmc.lplates.inbound.dtos.CompleteLessonResponse;
import com.dmc.lplates.inbound.dtos.RescheduleLessonRequest;
import com.dmc.lplates.inbound.dtos.LessonReasonRequest;
import com.dmc.lplates.inbound.models.EdtProgress;
import com.dmc.lplates.inbound.models.Instructor;
import com.dmc.lplates.inbound.models.LessonType;
import com.dmc.lplates.inbound.models.Role;
import com.dmc.lplates.inbound.models.User;
import com.dmc.lplates.service.BookingServiceImpl;
import com.dmc.lplates.service.BusinessValidationService;
import com.dmc.lplates.service.EdtProgressService;
import com.dmc.lplates.service.ResourceAuthorizationService;
import java.util.List;
import java.util.LinkedHashMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/lessons")
public class BookingsController {

    BookingServiceImpl bookingService;
    EdtProgressService edtProgressService;
    ResourceAuthorizationService authorizationService;
    BusinessValidationService validationService;

    @Autowired
    public BookingsController(BookingServiceImpl bookingService,
                              EdtProgressService edtProgressService,
                              ResourceAuthorizationService authorizationService,
                              BusinessValidationService validationService) {
        this.bookingService = bookingService;
        this.edtProgressService = edtProgressService;
        this.authorizationService = authorizationService;
        this.validationService = validationService;
    }

    @GetMapping("/{lessonId}")
    public ResponseEntity<Booking> getLessonById(@PathVariable Long lessonId, Authentication authentication) {
        User currentUser = authorizationService.currentUser(authentication);
        return ResponseEntity.ok(bookingService.withContacts(
                authorizationService.requireLessonParticipant(lessonId, currentUser)));
    }

    @PostMapping("/create")
    public ResponseEntity<?> createLesson(@RequestBody Booking lesson, Authentication authentication) {
        if (lesson.getLessonType() != null && !LessonType.isValid(lesson.getLessonType())) {
            return ResponseEntity.badRequest().body("Invalid lessonType. Must be one of: lesson, edt, test_car_hire");
        }
        User currentUser = (User) authentication.getPrincipal();
        lesson.setStudentId(currentUser.getId());
        validationService.prepareNewLesson(lesson);
        Booking created = bookingService.createBooking(lesson);
        return ResponseEntity.status(HttpStatus.CREATED).body(bookingService.withContacts(created));
    }

    @GetMapping("/")
    public ResponseEntity<List<Booking>> getAllLessons(Authentication authentication) {
        authorizationService.requireAdmin(authorizationService.currentUser(authentication));
        List<Booking> lessons = bookingService.getAllBookings();
        return ResponseEntity.ok(bookingService.withContacts(lessons));
    }

    @GetMapping("/pending")
    public ResponseEntity<List<Booking>> getPendingLessons(Authentication authentication) {
        authorizationService.requireAdmin(authorizationService.currentUser(authentication));
        List<Booking> lessons = bookingService.getAllPendingBookings();
        return ResponseEntity.ok(bookingService.withContacts(lessons));
    }

    @GetMapping("/instructor/{instructorId}")
    public ResponseEntity<List<Booking>> getLessonsByInstructor(@PathVariable Long instructorId,
                                                                 Authentication authentication) {
        User user = authorizationService.currentUser(authentication);
        Instructor instructor = authorizationService.requireHistoricalInstructor(instructorId);
        if (user.getRole() != Role.ADMIN && !user.getId().equals(instructor.getUserId())) {
            throw new org.springframework.security.access.AccessDeniedException("Only the owning instructor may list lessons");
        }
        List<Booking> lessons = bookingService.getLessonsByInstructorId(instructorId);
        return ResponseEntity.ok(bookingService.withContacts(lessons));
    }

    @GetMapping("/student/{studentId}")
    public ResponseEntity<List<Booking>> getLessonsByStudent(@PathVariable Long studentId,
                                                              Authentication authentication) {
        authorizationService.requireStudent(studentId, authorizationService.currentUser(authentication));
        List<Booking> lessons = bookingService.getLessonsByStudentId(studentId);
        return ResponseEntity.ok(bookingService.withContacts(lessons));
    }

    @GetMapping("/me")
    public ResponseEntity<List<Booking>> getMyLessons(Authentication authentication) {
        User user = authorizationService.currentUser(authentication);
        if (user.getRole() == Role.ADMIN) {
            return ResponseEntity.ok(bookingService.withContacts(bookingService.getAllBookings()));
        }
        LinkedHashMap<Long, Booking> lessons = new LinkedHashMap<>();
        bookingService.getLessonsByStudentId(user.getId()).forEach(lesson -> lessons.put(lesson.getLessonId(), lesson));
        Instructor instructor = authorizationService.findHistoricalInstructorProfile(user);
        if (instructor != null) {
            bookingService.getLessonsByInstructorId(instructor.getInstructorId())
                    .forEach(lesson -> lessons.put(lesson.getLessonId(), lesson));
        }
        return ResponseEntity.ok(bookingService.withContacts(List.copyOf(lessons.values())));
    }

    @PostMapping("/{lessonId}/reschedule")
    public ResponseEntity<Booking> rescheduleLesson(@PathVariable Long lessonId,
            @RequestBody RescheduleLessonRequest request, Authentication authentication) {
        User user = authorizationService.currentUser(authentication);
        Booking existing = authorizationService.requireLessonParticipant(lessonId, user);
        bookingService.withContacts(existing);
        authorizationService.requireStudent(existing.getStudentId(), user);
        return ResponseEntity.ok(bookingService.withContacts(bookingService.rescheduleBooking(existing,
                request.getScheduledDate(), request.getScheduledTime(), request.getReason())));
    }

    @PostMapping("/{lessonId}/cancel")
    public ResponseEntity<Booking> cancelLesson(@PathVariable Long lessonId,
            @RequestBody(required = false) LessonReasonRequest request, Authentication authentication) {
        Booking existing = authorizationService.requireLessonParticipant(
                lessonId, authorizationService.currentUser(authentication));
        bookingService.withContacts(existing);
        return ResponseEntity.ok(bookingService.withContacts(bookingService.cancelBooking(
                existing, request == null ? null : request.getReason(), false)));
    }

    @PostMapping("/{lessonId}/decline")
    public ResponseEntity<Booking> declineLesson(@PathVariable Long lessonId,
            @RequestBody(required = false) LessonReasonRequest request, Authentication authentication) {
        Booking existing = authorizationService.requireAssignedInstructor(
                lessonId, authorizationService.currentUser(authentication));
        bookingService.withContacts(existing);
        return ResponseEntity.ok(bookingService.withContacts(bookingService.cancelBooking(
                existing, request == null ? null : request.getReason(), true)));
    }

    @PostMapping("/confirm/{lessonId}")
    public ResponseEntity<Booking> confirmLesson(@PathVariable Long lessonId, Authentication authentication) {
        Booking existing = authorizationService.requireAssignedInstructor(
            lessonId, authorizationService.currentUser(authentication));
        bookingService.withContacts(existing);
        validationService.validateConfirmation(existing);
        Booking lesson = bookingService.confirmBooking(lessonId);
        if (lesson != null) {
            return ResponseEntity.ok(bookingService.withContacts(lesson));
        } else {
            return ResponseEntity.status(500).build();
        }
    }

    @PostMapping("/{lessonId}/complete")
    public ResponseEntity<CompleteLessonResponse> completeLesson(@PathVariable Long lessonId,
                                                                 @RequestBody(required = false) CompleteLessonRequest request,
                                                                 Authentication authentication) {
        User currentUser = authorizationService.currentUser(authentication);
        Booking existing = authorizationService.requireAssignedInstructor(lessonId, currentUser);
        bookingService.withContacts(existing);
        Integer edtModuleNumber = request != null ? request.getEdtModuleNumber() : null;
        String edtNote = request != null ? request.getEdtNote() : null;
        validationService.validateLessonCompletion(existing, edtModuleNumber);

        Long loggedByInstructorId = existing.getInstructorId();
        if (currentUser.getRole() != Role.ADMIN) {
            Instructor instructor = authorizationService.requireInstructorProfile(currentUser);
            loggedByInstructorId = instructor.getInstructorId();
        }

        Booking lesson = bookingService.completeBooking(existing, edtModuleNumber, edtNote, loggedByInstructorId);
        if (lesson == null) {
            return ResponseEntity.status(500).build();
        }
        EdtProgress progress = edtModuleNumber != null
                ? edtProgressService.getEdtProgressByStudentAndModule(lesson.getStudentId(), edtModuleNumber)
                : null;
        return ResponseEntity.ok(new CompleteLessonResponse(bookingService.withContacts(lesson), progress));
    }

    @PutMapping("/update/{lessonId}")
    public ResponseEntity<?> updateLesson(@PathVariable Long lessonId, @RequestBody Booking lesson,
                                          Authentication authentication) {
        if (lesson.getLessonType() != null && !LessonType.isValid(lesson.getLessonType())) {
            return ResponseEntity.badRequest().body("Invalid lessonType. Must be one of: lesson, edt, test_car_hire");
        }
        Booking existing = authorizationService.requireAssignedInstructor(
            lessonId, authorizationService.currentUser(authentication));
        bookingService.withContacts(existing);
        lesson.setLessonId(lessonId);
        validationService.prepareLessonUpdate(existing, lesson);
        Booking updated = bookingService.updateBooking(lesson);
        if (updated != null) {
            return ResponseEntity.ok(bookingService.withContacts(updated));
        } else {
            return ResponseEntity.status(500).build();
        }
    }
}
