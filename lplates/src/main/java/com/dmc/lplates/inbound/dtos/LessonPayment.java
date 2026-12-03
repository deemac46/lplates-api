package com.dmc.lplates.inbound.dtos;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;

/**
 * Payment state of a lesson. Only exchanged with the trusted web client through /internal/payments.
 * In an update only the payment fields are read, and null means "leave unchanged".
 */
public record LessonPayment(Long lessonId, Long studentId, Long instructorId, String status,
                            LocalDate scheduledDate, LocalTime scheduledTime, Integer durationMinutes,
                            BigDecimal price, String currency, String paymentStatus,
                            String stripeCheckoutSessionId, String stripePaymentIntentId,
                            String stripeChargeId, String stripeRefundId,
                            BigDecimal platformFeeAmount, BigDecimal instructorPayoutAmount) {
}
