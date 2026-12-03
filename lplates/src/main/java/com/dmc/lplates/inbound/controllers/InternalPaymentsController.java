package com.dmc.lplates.inbound.controllers;

import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.dmc.lplates.inbound.dtos.LessonPayment;
import com.dmc.lplates.inbound.dtos.PayoutAccount;
import com.dmc.lplates.service.PaymentRecordsService;

/**
 * Payment state for the trusted web client, which talks to Stripe.
 * Reachable only with the service token (see ServiceTokenFilter); user JWTs are refused.
 */
@RestController
@RequestMapping("/internal/payments")
public class InternalPaymentsController {

    private final PaymentRecordsService payments;

    public InternalPaymentsController(PaymentRecordsService payments) {
        this.payments = payments;
    }

    @GetMapping("/lessons/{lessonId}")
    public LessonPayment lessonPayment(@PathVariable long lessonId) {
        return payments.getLessonPayment(lessonId);
    }

    @PatchMapping("/lessons/{lessonId}")
    public LessonPayment updateLessonPayment(@PathVariable long lessonId, @RequestBody LessonPayment changes) {
        return payments.updateLessonPayment(lessonId, changes);
    }

    @GetMapping("/instructors/{instructorId}")
    public PayoutAccount payoutAccount(@PathVariable long instructorId) {
        return payments.getPayoutAccount(instructorId);
    }

    @PatchMapping("/instructors/{instructorId}")
    public PayoutAccount updatePayoutAccount(@PathVariable long instructorId, @RequestBody PayoutAccount changes) {
        return payments.updatePayoutAccount(instructorId, changes);
    }

    /** Applies a Stripe account.updated event, which identifies the instructor only by Stripe account. */
    @PatchMapping("/stripe-accounts/{stripeAccountId}")
    public ResponseEntity<Map<String, Integer>> updatePayoutStatus(@PathVariable String stripeAccountId,
                                                                   @RequestBody PayoutAccount changes) {
        return ResponseEntity.ok(Map.of("updated",
                payments.updatePayoutStatusByStripeAccount(stripeAccountId, changes)));
    }
}
