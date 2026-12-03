package com.dmc.lplates.database.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.dmc.lplates.inbound.models.InstructorPricing;
import com.dmc.lplates.service.ConflictException;
import com.dmc.lplates.service.ResourceNotFoundException;

class PricingRepositoryContractTest {
    @TempDir
    Path directory;

    @Test
    void ratesRoundTripByApiIdAndDuplicateDoesNotOverwrite() {
        BookingRepositoryHandler repository = repository("rates.db");
        repository.migrateSchema();
        InstructorPricing longer = repository.insertPricing(tier(90, "79.99"));
        InstructorPricing shorter = repository.insertPricing(tier(60, "55.25"));

        assertNotNull(shorter.getId());
        assertNotNull(longer.getId());
        assertEquals(List.of(60, 90), repository.getPricingByInstructorId(42).stream()
                .map(InstructorPricing::getDurationMinutes).toList());
        assertEquals(new BigDecimal("55.25"), repository.getPricingById(shorter.getId()).getPrice());
        assertThrows(ConflictException.class, () -> repository.insertPricing(tier(60, "1.00")));
        assertEquals(new BigDecimal("55.25"), repository.getPricingById(shorter.getId()).getPrice());
        repository.deletePricing(shorter.getId());
        assertEquals(1, repository.getPricingByInstructorId(42).size());
        assertThrows(ResourceNotFoundException.class, () -> repository.deletePricing(shorter.getId()));
    }

    @Test
    void failedDatabaseOperationsAreNotSuccessfulOrEmptyResponses() {
        BookingRepositoryHandler repository = repository("missing-schema.db");

        assertThrows(IllegalStateException.class, () -> repository.insertPricing(tier(60, "55")));
        assertThrows(IllegalStateException.class, () -> repository.getPricingByInstructorId(42));
        assertThrows(IllegalStateException.class, () -> repository.getPricingById(501));
        assertThrows(IllegalStateException.class, () -> repository.deletePricing(501));
    }

    @Test
    void instructorWithNoRatesReturnsEmptyList() {
        BookingRepositoryHandler repository = repository("empty.db");
        repository.migrateSchema();

        assertTrue(repository.getPricingByInstructorId(42).isEmpty());
    }

    private BookingRepositoryHandler repository(String filename) {
        return new BookingRepositoryHandler("jdbc:sqlite:" + directory.resolve(filename));
    }

    private InstructorPricing tier(int duration, String price) {
        InstructorPricing tier = new InstructorPricing();
        tier.setInstructorId(42L);
        tier.setDurationMinutes(duration);
        tier.setPrice(new BigDecimal(price));
        return tier;
    }
}
