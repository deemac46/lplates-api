package com.dmc.lplates.service;

import com.dmc.lplates.inbound.models.Booking;
import com.dmc.lplates.inbound.models.EdtProgress;
import com.dmc.lplates.inbound.models.Feedback;
import com.dmc.lplates.inbound.models.Instructor;
import com.dmc.lplates.inbound.models.InstructorPricing;
import com.dmc.lplates.inbound.models.LessonType;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;

@Service
public class BusinessValidationService {

    private static final Set<Integer> ALLOWED_DURATIONS = Set.of(30, 45, 60, 90, 120);

    private final BookingServiceImpl bookingService;
    private final InstructorsServiceImpl instructorsService;
    private final InstructorPricingServiceImpl pricingService;
    private final FeedbackServiceImpl feedbackService;

    public BusinessValidationService(BookingServiceImpl bookingService,
                                     InstructorsServiceImpl instructorsService,
                                     InstructorPricingServiceImpl pricingService,
                                     FeedbackServiceImpl feedbackService) {
        this.bookingService = bookingService;
        this.instructorsService = instructorsService;
        this.pricingService = pricingService;
        this.feedbackService = feedbackService;
    }

    public void prepareNewLesson(Booking lesson) {
        validateLessonFields(lesson, true);
        Instructor instructor = instructorsService.getInstructorById(lesson.getInstructorId());
        if (instructor == null || Boolean.TRUE.equals(instructor.getArchived())) {
            throw new ResourceNotFoundException("Instructor not found");
        }
        if (!"approved".equalsIgnoreCase(instructor.getApprovalStatus())) {
            throw new ConflictException("Instructor is not approved for bookings");
        }
        if (Boolean.FALSE.equals(instructor.getAvailable())) {
            throw new ConflictException("Instructor is unavailable for bookings");
        }

        BigDecimal price = resolvePrice(lesson, instructor);
        if (price == null || price.compareTo(BigDecimal.ZERO) < 0) {
            throw new ConflictException("Instructor booking price must be zero or greater");
        }
        lesson.setPrice(price);
        lesson.setCurrency("EUR");
        lesson.setStatus("pending");
        lesson.setPaymentStatus("unpaid");
        lesson.setEdtCompleted(false);
        lesson.setLessonId(null);
        lesson.setCancellationReason("");
        lesson.setCreatedAt(null);
        lesson.setUpdatedAt(null);
        rejectBookingConflict(lesson, null);
    }

    public void validateNewInstructor(long userId) {
        if (instructorsService.getInstructorByUserId(userId) != null) {
            throw new ConflictException("An instructor profile already exists for this user");
        }
    }

    /**
     * Checks the supplied profile fields; null means "not supplied". {@code existing} is the stored
     * profile for an update, or null when the profile is being created.
     */
    public void validateInstructorProfile(Instructor profile, Instructor existing) {
        if (profile.getTransmission() != null && !profile.getTransmission().isBlank()
                && !Set.of("manual", "automatic", "both").contains(profile.getTransmission())) {
            throw new IllegalArgumentException("transmission must be one of: manual, automatic, both");
        }
        if (profile.getGender() != null && !profile.getGender().isBlank()
                && !Set.of("male", "female", "other", "prefer_not_say").contains(profile.getGender())) {
            throw new IllegalArgumentException("gender must be one of: male, female, other, prefer_not_say");
        }
        if (profile.getYearsExperience() != null
                && (profile.getYearsExperience() < 0 || profile.getYearsExperience() > 80)) {
            throw new IllegalArgumentException("yearsExperience must be between 0 and 80");
        }
        if (profile.getLatitude() != null && Math.abs(profile.getLatitude()) > 90) {
            throw new IllegalArgumentException("latitude must be between -90 and 90");
        }
        if (profile.getLongitude() != null && Math.abs(profile.getLongitude()) > 180) {
            throw new IllegalArgumentException("longitude must be between -180 and 180");
        }
        if (profile.getTestCarHirePrice() != null && profile.getTestCarHirePrice().compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("testCarHirePrice must be zero or greater");
        }
        Boolean offers = profile.getOffersTestCarHire() != null || existing == null
                ? profile.getOffersTestCarHire() : existing.getOffersTestCarHire();
        BigDecimal price = profile.getTestCarHirePrice() != null || existing == null
                ? profile.getTestCarHirePrice() : existing.getTestCarHirePrice();
        if (Boolean.TRUE.equals(offers) && price == null) {
            throw new IllegalArgumentException("testCarHirePrice is required when offering test car hire");
        }
    }

    public void prepareLessonUpdate(Booking existing, Booking proposed) {
        if (!Set.of("pending", "confirmed").contains(existing.getStatus())) {
            throw new ConflictException("Terminal lessons cannot be updated");
        }
        if ((proposed.getStatus() != null && !proposed.getStatus().equals(existing.getStatus()))
                || (proposed.getStudentId() != null && !proposed.getStudentId().equals(existing.getStudentId()))
                || (proposed.getInstructorId() != null && !proposed.getInstructorId().equals(existing.getInstructorId()))
                || (proposed.getScheduledDate() != null && !proposed.getScheduledDate().equals(existing.getScheduledDate()))
                || (proposed.getScheduledTime() != null && !proposed.getScheduledTime().equals(existing.getScheduledTime()))
                || (proposed.getDurationMinutes() != 0 && proposed.getDurationMinutes() != existing.getDurationMinutes())
                || (proposed.getLessonType() != null && !proposed.getLessonType().equals(existing.getLessonType()))
                || (proposed.getEdtModule() != null && !proposed.getEdtModule().equals(existing.getEdtModule()))
                || (proposed.getEdtCompleted() != null && !proposed.getEdtCompleted().equals(existing.getEdtCompleted()))
                || (proposed.getCancellationReason() != null && !proposed.getCancellationReason().equals(existing.getCancellationReason()))
                || (proposed.getPaymentStatus() != null && !proposed.getPaymentStatus().equals(existing.getPaymentStatus()))
                || (proposed.getPrice() != null && proposed.getPrice().compareTo(existing.getPrice()) != 0)
                || (proposed.getCurrency() != null && !proposed.getCurrency().equals(existing.getCurrency()))) {
            throw new ConflictException("Generic update may only change notes; use dedicated lesson actions");
        }
        proposed.setRevision(existing.getRevision());
        proposed.setScheduledDate(existing.getScheduledDate());
        proposed.setScheduledTime(existing.getScheduledTime());
        proposed.setDurationMinutes(existing.getDurationMinutes());
        proposed.setStatus(existing.getStatus());
        proposed.setStudentId(existing.getStudentId());
        proposed.setInstructorId(existing.getInstructorId());
        proposed.setLessonType(existing.getLessonType());
        proposed.setEdtModule(existing.getEdtModule());
        proposed.setEdtCompleted(existing.getEdtCompleted());
        proposed.setCancellationReason(existing.getCancellationReason());
        proposed.setPrice(existing.getPrice());
        proposed.setCurrency(existing.getCurrency());
        proposed.setPaymentStatus(existing.getPaymentStatus());
    }

    public void validateConfirmation(Booking lesson) {
        if (!"pending".equalsIgnoreCase(lesson.getStatus())) {
            throw new ConflictException("Only pending lessons can be confirmed");
        }
    }

    public void validateLessonCompletion(Booking lesson, Integer edtModuleNumber) {
        if (!"confirmed".equalsIgnoreCase(lesson.getStatus())) {
            throw new ConflictException("Only confirmed lessons can be completed");
        }
        if (edtModuleNumber == null) {
            return;
        }
        EdtProgress progress = new EdtProgress();
        progress.setModuleNumber(edtModuleNumber);
        validateEdtModule(progress, lesson);
    }

    public void validatePricing(InstructorPricing pricing) {
        if (pricing.getInstructorId() == null) {
            throw new IllegalArgumentException("instructorId is required");
        }
        if (pricing.getDurationMinutes() == null || !ALLOWED_DURATIONS.contains(pricing.getDurationMinutes())) {
            throw new IllegalArgumentException("durationMinutes must be one of: 30, 45, 60, 90, 120");
        }
        if (pricing.getPrice() == null || pricing.getPrice().compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("price must be zero or greater");
        }
        boolean duplicate = pricingService.getPricingByInstructorId(pricing.getInstructorId()).stream()
                .anyMatch(existing -> existing.getDurationMinutes().equals(pricing.getDurationMinutes()));
        if (duplicate) {
            throw new ConflictException("A pricing tier already exists for this duration");
        }
    }

    public void validateFeedback(Feedback feedback, Booking lesson) {
        validateFeedbackEdit(feedback, lesson);
        if (feedbackService.getFeedbackByLessonId(lesson.getLessonId()) != null) {
            throw new ConflictException("Feedback already exists for this lesson");
        }
    }

    public void validateFeedbackEdit(Feedback feedback, Booking lesson) {
        if (feedback.getRating() == null || feedback.getRating() < 1 || feedback.getRating() > 5) {
            throw new IllegalArgumentException("rating must be between 1 and 5");
        }
        if (!lesson.getStudentId().equals(feedback.getAuthorId())) {
            throw new IllegalArgumentException("Only the lesson learner may submit feedback");
        }
        if (!"completed".equalsIgnoreCase(lesson.getStatus())) {
            throw new ConflictException("Feedback may only be submitted for a completed lesson");
        }
    }

    public void validateEdtProgress(EdtProgress progress, Booking lesson) {
        validateEdtModule(progress, lesson);
        if (!"completed".equalsIgnoreCase(lesson.getStatus())) {
            throw new ConflictException("The EDT lesson must be completed first");
        }
    }

    private void validateEdtModule(EdtProgress progress, Booking lesson) {
        if (progress.getModuleNumber() == null || progress.getModuleNumber() < 1 || progress.getModuleNumber() > 12) {
            throw new IllegalArgumentException("moduleNumber must be between 1 and 12");
        }
        if (!"edt".equalsIgnoreCase(lesson.getLessonType())) {
            throw new ConflictException("EDT progress requires an EDT lesson");
        }
        if (lesson.getEdtModule() != null && !lesson.getEdtModule().isBlank()) {
            String expectedModule = String.format("edt_%02d", progress.getModuleNumber());
            if (!expectedModule.equalsIgnoreCase(lesson.getEdtModule())) {
                throw new ConflictException("moduleNumber does not match the lesson EDT module");
            }
        }
    }

    private void validateLessonFields(Booking lesson, boolean requireFuture) {
        if (lesson.getInstructorId() == null) {
            throw new IllegalArgumentException("instructorId is required");
        }
        if (lesson.getScheduledDate() == null || lesson.getScheduledTime() == null) {
            throw new IllegalArgumentException("scheduledDate and scheduledTime are required");
        }
        if (requireFuture && !LocalDateTime.of(lesson.getScheduledDate(), lesson.getScheduledTime())
                .isAfter(LocalDateTime.now())) {
            throw new IllegalArgumentException("Lesson must be scheduled in the future");
        }
        if (!ALLOWED_DURATIONS.contains(lesson.getDurationMinutes())) {
            throw new IllegalArgumentException("durationMinutes must be one of: 30, 45, 60, 90, 120");
        }
        if (!LessonType.isValid(lesson.getLessonType())) {
            throw new IllegalArgumentException("lessonType must be one of: lesson, edt, test_car_hire");
        }
    }

    private BigDecimal resolvePrice(Booking lesson, Instructor instructor) {
        if ("test_car_hire".equalsIgnoreCase(lesson.getLessonType())) {
            if (!Boolean.TRUE.equals(instructor.getOffersTestCarHire()) || instructor.getTestCarHirePrice() == null) {
                throw new ConflictException("Instructor does not offer test car hire");
            }
            return instructor.getTestCarHirePrice();
        }
        return pricingService.getPricingByInstructorId(lesson.getInstructorId()).stream()
                .filter(pricing -> pricing.getDurationMinutes().equals(lesson.getDurationMinutes()))
                .findFirst()
                .orElseThrow(() -> new ConflictException("No instructor pricing exists for this duration"))
                .getPrice();
    }

    private void rejectBookingConflict(Booking candidate, Long ignoredLessonId) {
        LocalDateTime candidateStart = LocalDateTime.of(candidate.getScheduledDate(), candidate.getScheduledTime());
        LocalDateTime candidateEnd = candidateStart.plusMinutes(candidate.getDurationMinutes());
        List<Booking> lessons = bookingService.getLessonsByInstructorId(candidate.getInstructorId());
        boolean conflict = lessons.stream()
                .filter(existing -> ignoredLessonId == null || !ignoredLessonId.equals(existing.getLessonId()))
                .filter(existing -> Set.of("pending", "confirmed").contains(existing.getStatus().toLowerCase()))
                .filter(existing -> existing.getScheduledDate() != null && existing.getScheduledTime() != null)
                .anyMatch(existing -> {
                    LocalDateTime existingStart = LocalDateTime.of(existing.getScheduledDate(), existing.getScheduledTime());
                    LocalDateTime existingEnd = existingStart.plusMinutes(existing.getDurationMinutes());
                    return candidateStart.isBefore(existingEnd) && existingStart.isBefore(candidateEnd);
                });
        if (conflict) {
            throw new ConflictException("Instructor already has an overlapping lesson");
        }
    }

}