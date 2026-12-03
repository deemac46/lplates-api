package com.dmc.lplates.service;

import java.util.List;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.dmc.lplates.database.repository.InstructorRepository;
import com.dmc.lplates.database.repository.AccountArchiveRepository;
import com.dmc.lplates.database.repository.UserRepository;
import com.dmc.lplates.inbound.models.Instructor;
import com.dmc.lplates.inbound.models.Role;
import com.dmc.lplates.inbound.models.User;

@Service
public class InstructorsServiceImpl implements InstructorsService {

    private final InstructorRepository instructorRepository;
    private final AccountArchiveRepository archiveRepository;
    private final BookingService bookingService;
    private final UserRepository userRepository;

    public InstructorsServiceImpl(@Autowired InstructorRepository instructorRepository,
                                  AccountArchiveRepository archiveRepository, BookingService bookingService,
                                  UserRepository userRepository) {
        this.instructorRepository = instructorRepository;
        this.archiveRepository = archiveRepository;
        this.bookingService = bookingService;
        this.userRepository = userRepository;
    }

    @Override
    public List<Instructor> getAllInstructors() {
        return instructorRepository.getAllInstructors();
    }

    @Override
    public List<Instructor> getAvailableInstructors() {
        return instructorRepository.getAvailableInstructors();
    }

    @Override
    public Instructor getInstructorById(Long instructorId) {
        return instructorRepository.getInstructorById(instructorId);
    }

    @Override
    public Instructor createInstructor(Instructor instructor) {
        User owner = instructor.getUserId() == null ? null : userRepository.findById(instructor.getUserId());
        if (owner == null) {
            throw new ResourceNotFoundException("The instructor profile must belong to an existing user");
        }
        Long instructorId = instructorRepository.createInstructor(instructor);
        if (instructorId == null) {
            throw new IllegalStateException("Failed to create instructor");
        }
        Instructor created = instructorRepository.getInstructorById(instructorId);
        if (created == null) {
            throw new IllegalStateException("Instructor created but could not be loaded");
        }
        // A learner who applies becomes an instructor account, so the owner-only endpoints accept them.
        if (owner.getRole() == Role.LEARNER) {
            userRepository.updateRole(owner.getId(), Role.INSTRUCTOR);
        }
        return created;
    }

    @Override
    public Instructor getInstructorWithLessons(Long instructorId) {
        Instructor instructor = instructorRepository.getInstructorById(instructorId);
        if (instructor != null) {
            instructor.setLessons(bookingService.withContacts(bookingService.getLessonsByInstructorId(instructorId)));
        }
        return instructor;
    }

    @Override
    public Instructor getInstructorByUserId(Long userId) {
        return instructorRepository.getInstructorByUserId(userId);
    }

    @Override
    public List<Instructor> getPendingInstructors() {
        return instructorRepository.getPendingInstructors();
    }

    @Override
    public Instructor updateApprovalStatus(Long instructorId, String approvalStatus) {
        return instructorRepository.updateApprovalStatus(instructorId, approvalStatus);
    }

    @Override
    public Instructor updateAvailability(Long instructorId, boolean available) {
        return instructorRepository.updateAvailability(instructorId, available);
    }

    @Override
    public Instructor updateProfilePicture(Long instructorId, String profilePicture) {
        return instructorRepository.updateProfilePicture(instructorId, profilePicture);
    }

    @Override
    public Instructor updateProfile(Long instructorId, Instructor changes) {
        return instructorRepository.updateProfile(instructorId, changes);
    }

    @Override
    public boolean archiveInstructor(long instructorId) {
        return archiveRepository.archiveInstructor(instructorId);
    }
}
