package com.dmc.lplates.inbound.dtos;

import java.util.List;

import com.dmc.lplates.inbound.models.Instructor;

/** The fields of a bookable instructor that anyone, signed in or not, may see. */
public record PublicInstructor(Long instructorId, String firstName, String lastName, String transmission,
                               Integer yearsExperience, Double rating, Integer reviewsCount,
                               String carMake, String carModel, List<String> locations, String county,
                               String areasCovered, Double latitude, Double longitude, String profilePicture,
                               String description, Boolean offersTestCarHire, Boolean hasAdaptedVehicle) {

    public static PublicInstructor of(Instructor instructor) {
        return new PublicInstructor(instructor.getInstructorId(), instructor.getFirstName(),
                instructor.getLastName(), instructor.getTransmission(), instructor.getYearsExperience(),
                instructor.getRating(), instructor.getReviewsCount(), instructor.getCarMake(),
                instructor.getCarModel(), instructor.getLocations(), instructor.getCounty(),
                instructor.getAreasCovered(), instructor.getLatitude(), instructor.getLongitude(),
                instructor.getProfilePicture(), instructor.getDescription(), instructor.getOffersTestCarHire(),
                instructor.getHasAdaptedVehicle());
    }
}
