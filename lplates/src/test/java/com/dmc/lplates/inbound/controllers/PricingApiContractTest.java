package com.dmc.lplates.inbound.controllers;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.dmc.lplates.service.InstructorPricingServiceImpl;
import com.dmc.lplates.service.UserService;

@SpringBootTest
@AutoConfigureMockMvc
class PricingApiContractTest {
    private static final Path DATABASE = Path.of(
            System.getProperty("java.io.tmpdir"), "lplates-pricing-" + UUID.randomUUID() + ".db");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("app.database.url", () -> "jdbc:sqlite:" + DATABASE);
    }

    @AfterAll
    static void cleanup() throws Exception {
        Files.deleteIfExists(DATABASE);
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    ObjectMapper mapper;

    @Autowired
    InstructorPricingServiceImpl pricingService;

    @Autowired
    UserService userService;

    private String instructorToken;
    private String learnerToken;
    private long instructorId;

    @BeforeEach
    void accounts() throws Exception {
        instructorToken = register("INSTRUCTOR");
        learnerToken = register("LEARNER");
        MvcResult response = mvc.perform(post("/instructors/create")
                        .header("Authorization", "Bearer " + instructorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"firstName":"Pat","lastName":"Instructor","county":"Dublin",
                                 "areasCovered":"","adaptedVehicleTypes":"","disabilityExperience":""}
                                """))
                .andExpect(status().isCreated())
                .andReturn();
        instructorId = mapper.readTree(response.getResponse().getContentAsString()).get("instructorId").asLong();
    }

    @Test
    void learnerCanReadRatesButCannotCreateOrDeleteThem() throws Exception {
        long pricingId = createRate(60, "55.25");

        mvc.perform(get("/pricing/instructor/{id}", instructorId)
                        .header("Authorization", "Bearer " + learnerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(pricingId))
                .andExpect(jsonPath("$[0].instructorId").value(instructorId))
                .andExpect(jsonPath("$[0].durationMinutes").value(60))
                .andExpect(jsonPath("$[0].price").value(55.25));
        mvc.perform(post("/pricing/create")
                        .header("Authorization", "Bearer " + learnerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"durationMinutes\":90,\"price\":70}"))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/pricing/{id}", pricingId)
                        .header("Authorization", "Bearer " + learnerToken))
                .andExpect(status().isForbidden());
        mvc.perform(get("/pricing/instructor/{id}", instructorId))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void emptyRatesAreAnArrayAndMissingInstructorIsNotFound() throws Exception {
        mvc.perform(get("/pricing/instructor/{id}", instructorId)
                        .header("Authorization", "Bearer " + learnerToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray())
                .andExpect(jsonPath("$").isEmpty());
        mvc.perform(get("/pricing/instructor/999999")
                        .header("Authorization", "Bearer " + learnerToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void createUsesAuthenticatedInstructorAndDuplicateDoesNotOverwriteRate() throws Exception {
        createRate(60, "55.25");
        mvc.perform(post("/pricing/create")
                        .header("Authorization", "Bearer " + instructorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"instructorId\":999999,\"durationMinutes\":60,\"price\":\"1.00\"}"))
                .andExpect(status().isConflict());
        mvc.perform(get("/pricing/instructor/{id}", instructorId)
                        .header("Authorization", "Bearer " + instructorToken))
                .andExpect(jsonPath("$[0].price").value(55.25));
    }

    @Test
    void onlyOwnerCanDeleteAndSecondDeleteIsNotFound() throws Exception {
        long pricingId = createRate(45, "25.00");
        String otherInstructor = register("INSTRUCTOR");
        mvc.perform(delete("/pricing/{id}", pricingId)
                        .header("Authorization", "Bearer " + otherInstructor))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/pricing/{id}", pricingId)
                        .header("Authorization", "Bearer " + instructorToken))
                .andExpect(status().isNoContent());
        mvc.perform(delete("/pricing/{id}", pricingId)
                        .header("Authorization", "Bearer " + instructorToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void unsupportedDurationAndNegativePriceAreRejected() throws Exception {
        for (String body : new String[] {
                "{\"durationMinutes\":150,\"price\":55}",
                "{\"durationMinutes\":60,\"price\":-1}"
        }) {
            mvc.perform(post("/pricing/create")
                            .header("Authorization", "Bearer " + instructorToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(body))
                    .andExpect(status().isUnprocessableEntity());
        }
    }

    @Test
    void profileArchiveIsOwnerScopedAndKeepsRates() throws Exception {
        long rateId = createRate(60, "55.25");
        mvc.perform(delete("/instructors/{id}", instructorId)
                        .header("Authorization", "Bearer " + register("INSTRUCTOR")))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/instructors/{id}", instructorId)
                        .header("Authorization", "Bearer " + instructorToken))
                .andExpect(status().isNoContent());
        mvc.perform(get("/instructors/{id}", instructorId)
                        .header("Authorization", "Bearer " + learnerToken))
                .andExpect(status().isNotFound());
        mvc.perform(get("/pricing/instructor/{id}", instructorId)
                        .header("Authorization", "Bearer " + learnerToken))
                .andExpect(status().isNotFound());
        mvc.perform(get("/users/me").header("Authorization", "Bearer " + instructorToken))
                .andExpect(status().isOk());
        assertNotNull(pricingService.getPricingById(rateId));
    }

    @Test
    void accountArchivePreservesRecordsAndRevokesExistingJwtAndLogin() throws Exception {
        long rateId = createRate(60, "55.25");
        MvcResult me = mvc.perform(get("/users/me")
                        .header("Authorization", "Bearer " + instructorToken))
                .andReturn();
        JsonNode user = mapper.readTree(me.getResponse().getContentAsString());
        long userId = user.get("id").asLong();
        MvcResult admin = mvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"admin123\"}"))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode administrator = mapper.readTree(admin.getResponse().getContentAsString());
        String adminToken = administrator.get("token").asText();
        mvc.perform(delete("/users/{id}", userId)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isNoContent());
        mvc.perform(get("/users/me").header("Authorization", "Bearer " + instructorToken))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + user.get("username").asText()
                                + "\",\"password\":\"test-password\"}"))
                .andExpect(status().isUnauthorized());
        assertFalse(userService.getUserById(userId).getActive());
        assertNotNull(pricingService.getPricingById(rateId));
        mvc.perform(delete("/users/{id}", userId)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isNotFound());
        mvc.perform(delete("/users/{id}", administrator.get("userId").asLong())
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isConflict());
        assertTrue(userService.getUserById(administrator.get("userId").asLong()).getActive());
    }

    private long createRate(int duration, String price) throws Exception {
        MvcResult response = mvc.perform(post("/pricing/create")
                        .header("Authorization", "Bearer " + instructorToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"instructorId":999999,"durationMinutes":%d,"price":"%s"}
                                """.formatted(duration, price)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.instructorId").value(instructorId))
                .andReturn();
        return mapper.readTree(response.getResponse().getContentAsString()).get("id").asLong();
    }

    private String register(String role) throws Exception {
        String unique = UUID.randomUUID().toString();
        MvcResult result = mvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"pricing-%s","email":"%s@example.test","password":"test-password","role":"%s"}
                                """.formatted(unique, unique, role)))
                .andExpect(status().isCreated())
                .andReturn();
        JsonNode response = mapper.readTree(result.getResponse().getContentAsString());
        return response.get("token").asText();
    }
}
