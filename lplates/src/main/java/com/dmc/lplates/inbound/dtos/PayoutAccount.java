package com.dmc.lplates.inbound.dtos;

/**
 * Stripe Connect state for an instructor. Only exchanged with the trusted web client
 * through /internal/payments; never part of the public instructor profile.
 * In an update, null means "leave unchanged".
 */
public record PayoutAccount(Long instructorId, Long userId, String email, String stripeAccountId,
                            Boolean detailsSubmitted, Boolean chargesEnabled, Boolean payoutsEnabled) {
}
