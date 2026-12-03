package com.dmc.lplates.database.repository;

import java.util.List;

import com.dmc.lplates.inbound.dtos.PayoutAccount;
import com.dmc.lplates.inbound.models.Instructor;

public interface InstructorRepository {

    List<Instructor> getAllInstructors();

    List<Instructor> getAvailableInstructors();

    Instructor getInstructorById(Long instructorId);

    Long createInstructor(Instructor instructor);

    Instructor getInstructorByUserId(Long userId);

    List<Instructor> getPendingInstructors();

    Instructor updateApprovalStatus(Long instructorId, String approvalStatus);

    Instructor updateAvailability(Long instructorId, boolean available);

    Instructor updateProfilePicture(Long instructorId, String profilePicture);

    /** Applies the non-null owner-editable fields of {@code changes}; returns null if the profile is missing. */
    Instructor updateProfile(Long instructorId, Instructor changes);

    PayoutAccount getPayoutAccount(long instructorId);

    PayoutAccount updatePayoutAccount(long instructorId, PayoutAccount changes);

    int updatePayoutStatusByStripeAccount(String stripeAccountId, PayoutAccount changes);
}
