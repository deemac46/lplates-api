package com.dmc.lplates.service;

import java.math.BigDecimal;
import java.util.Set;

import org.springframework.stereotype.Service;

import com.dmc.lplates.database.repository.BookingRepository;
import com.dmc.lplates.database.repository.InstructorRepository;
import com.dmc.lplates.inbound.dtos.LessonPayment;
import com.dmc.lplates.inbound.dtos.PayoutAccount;

/** Stores the payment state that the web client learns from Stripe. */
@Service
public class PaymentRecordsService {

    private static final Set<String> PAYMENT_STATUSES =
            Set.of("unpaid", "awaiting", "paid", "refund_pending", "refunded");
    private static final int MAX_REFERENCE_LENGTH = 255;

    private final BookingRepository bookings;
    private final InstructorRepository instructors;

    public PaymentRecordsService(BookingRepository bookings, InstructorRepository instructors) {
        this.bookings = bookings;
        this.instructors = instructors;
    }

    public LessonPayment getLessonPayment(long lessonId) {
        LessonPayment payment = bookings.getLessonPayment(lessonId);
        if (payment == null) {
            throw new ResourceNotFoundException("Lesson not found");
        }
        return payment;
    }

    public LessonPayment updateLessonPayment(long lessonId, LessonPayment changes) {
        if (changes.paymentStatus() != null && !PAYMENT_STATUSES.contains(changes.paymentStatus())) {
            throw new IllegalArgumentException(
                    "paymentStatus must be one of: unpaid, awaiting, paid, refund_pending, refunded");
        }
        reference("stripeCheckoutSessionId", changes.stripeCheckoutSessionId());
        reference("stripePaymentIntentId", changes.stripePaymentIntentId());
        reference("stripeChargeId", changes.stripeChargeId());
        reference("stripeRefundId", changes.stripeRefundId());
        amount("platformFeeAmount", changes.platformFeeAmount());
        amount("instructorPayoutAmount", changes.instructorPayoutAmount());
        return bookings.updateLessonPayment(lessonId, changes);
    }

    public PayoutAccount getPayoutAccount(long instructorId) {
        PayoutAccount account = instructors.getPayoutAccount(instructorId);
        if (account == null) {
            throw new ResourceNotFoundException("Instructor not found");
        }
        return account;
    }

    public PayoutAccount updatePayoutAccount(long instructorId, PayoutAccount changes) {
        reference("stripeAccountId", changes.stripeAccountId());
        PayoutAccount updated = instructors.updatePayoutAccount(instructorId, changes);
        if (updated == null) {
            throw new ResourceNotFoundException("Instructor not found");
        }
        return updated;
    }

    public int updatePayoutStatusByStripeAccount(String stripeAccountId, PayoutAccount changes) {
        if (stripeAccountId == null || stripeAccountId.isBlank()) {
            throw new IllegalArgumentException("stripeAccountId is required");
        }
        return instructors.updatePayoutStatusByStripeAccount(stripeAccountId, changes);
    }

    private void reference(String name, String value) {
        if (value != null && value.length() > MAX_REFERENCE_LENGTH) {
            throw new IllegalArgumentException(name + " must be at most " + MAX_REFERENCE_LENGTH + " characters");
        }
    }

    private void amount(String name, BigDecimal value) {
        if (value != null && value.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException(name + " must be zero or greater");
        }
    }
}
