package com.dmc.lplates.inbound.controllers;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** Instructor profiles and payment state as the web client uses them, with no shared database. */
@SpringBootTest
@AutoConfigureMockMvc
class InstructorProfileApiContractTest {
    private static final String SERVICE_TOKEN = "test-only-service-token-0123456789abcdef";
    private static final Path DATABASE = databasePath();
    private static final Path UPLOADS = DATABASE.getParent().resolve("uploads-" + UUID.randomUUID());

    private static Path databasePath() {
        try {
            Path directory = Path.of("target", "booking-contract-data");
            Files.createDirectories(directory);
            return directory.resolve("profiles-" + UUID.randomUUID() + ".db").toAbsolutePath();
        } catch (java.io.IOException error) {
            throw new IllegalStateException(error);
        }
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("app.database.url", () -> "jdbc:sqlite:" + DATABASE);
        properties.add("mockdata.enabled", () -> false);
        properties.add("app.service.token", () -> SERVICE_TOKEN);
        properties.add("app.upload.dir", UPLOADS::toString);
    }

    @AfterAll
    static void cleanup() throws Exception {
        Files.deleteIfExists(DATABASE);
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;

    private String admin;
    private String owner;
    private String ownerEmail;
    private long instructorId;

    @BeforeEach
    void accounts() throws Exception {
        admin = json(mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"admin\",\"password\":\"admin123\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("token").asText();
        owner = register("INSTRUCTOR", "Orla", "Owner");
        ownerEmail = response(get("/users/me"), owner, 200).get("email").asText();
        JsonNode created = response(body(post("/instructors/create"), """
                {"firstName":"Forged","lastName":"Name","email":"forged@example.test",
                 "approvalStatus":"approved","rating":5.0,"reviewsCount":99,"archived":true,
                 "profilePicture":"https://example.test/tracker.png",
                 "phoneNumber":"+3531234567","transmission":"manual","county":"Dublin",
                 "areasCovered":"Rathmines","latitude":53.32,"longitude":-6.26,"locations":["Rathmines","Ranelagh"]}
                """), owner, 201);
        instructorId = created.get("instructorId").asLong();
        assertEquals("pending", created.get("approvalStatus").asText());
        assertEquals("Orla", created.get("firstName").asText());
        assertEquals("Owner", created.get("lastName").asText());
        assertEquals(ownerEmail, created.get("email").asText());
        assertTrue(created.get("rating").isNull());
        assertEquals(0, created.get("reviewsCount").asInt());
        assertFalse(created.get("archived").asBoolean());
        assertTrue(created.get("profilePicture").isNull());
    }

    @Test
    void ownerPatchChangesOnlySuppliedEditableFields() throws Exception {
        JsonNode updated = response(body(patch("/instructors/{id}", instructorId), """
                {"offersTestCarHire":true,"testCarHirePrice":75.50,"description":"Calm and patient",
                 "approvalStatus":"approved","rating":4.9,"available":false,"archived":true,
                 "firstName":"Forged","userId":1}
                """), owner, 200);
        assertTrue(updated.get("offersTestCarHire").asBoolean());
        assertEquals(75.50, updated.get("testCarHirePrice").asDouble());
        assertEquals("Calm and patient", updated.get("description").asText());
        assertEquals("manual", updated.get("transmission").asText());
        assertEquals("Rathmines", updated.get("locations").get(0).asText());
        assertEquals("pending", updated.get("approvalStatus").asText());
        assertTrue(updated.get("rating").isNull());
        assertTrue(updated.get("available").asBoolean());
        assertFalse(updated.get("archived").asBoolean());
        assertEquals("Orla", updated.get("firstName").asText());

        response(body(patch("/instructors/{id}", instructorId), "{\"transmission\":\"hovercraft\"}"), owner, 422);
        response(body(patch("/instructors/{id}", instructorId), "{\"testCarHirePrice\":-1}"), owner, 422);
        String stranger = register("INSTRUCTOR", "Sam", "Stranger");
        response(body(patch("/instructors/{id}", instructorId), "{\"description\":\"Hijacked\"}"), stranger, 403);
        response(body(patch("/instructors/{id}", instructorId), "{\"description\":\"Fixed by support\"}"), admin, 200);
        assertEquals("Fixed by support",
                response(get("/instructors/{id}", instructorId), owner, 200).get("description").asText());
        mvc.perform(body(patch("/instructors/{id}", instructorId), "{}")).andExpect(status().isUnauthorized());
    }

    @Test
    void offeringTestCarHireNeedsAPrice() throws Exception {
        response(body(patch("/instructors/{id}", instructorId), "{\"offersTestCarHire\":true}"), owner, 422);
        response(body(patch("/instructors/{id}", instructorId),
                "{\"offersTestCarHire\":true,\"testCarHirePrice\":60}"), owner, 200);
        response(body(patch("/instructors/{id}", instructorId), "{\"offersTestCarHire\":false}"), owner, 200);
    }

    @Test
    void learnerWhoAppliesBecomesAnInstructorAccountWithOneProfile() throws Exception {
        String learner = register("LEARNER", "Lee", "Learner");
        response(get("/instructors/me"), learner, 404);
        JsonNode profile = response(body(post("/instructors/create"), "{\"phoneNumber\":\"0851234567\"}"), learner, 201);
        assertEquals("pending", profile.get("approvalStatus").asText());
        assertEquals("Lee", profile.get("firstName").asText());
        assertEquals("INSTRUCTOR", response(get("/users/me"), learner, 200).get("role").asText());
        assertEquals(profile.get("instructorId").asLong(),
                response(get("/instructors/me"), learner, 200).get("instructorId").asLong());
        response(body(patch("/instructors/{id}", profile.get("instructorId").asLong()),
                "{\"carMake\":\"Toyota\"}"), learner, 200);
        response(body(post("/instructors/create"), "{}"), learner, 409);
    }

    @Test
    void publicDirectoryNeedsNoSignInAndShowsOnlyApprovedPublicFields() throws Exception {
        assertEquals(0, json(mvc.perform(get("/instructors/public")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).size());
        approve();

        String body = mvc.perform(get("/instructors/public")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode listed = json(body);
        assertEquals(1, listed.size());
        assertEquals(instructorId, listed.get(0).get("instructorId").asLong());
        assertEquals("Orla", listed.get(0).get("firstName").asText());
        assertEquals(53.32, listed.get(0).get("latitude").asDouble());
        for (String privateField : new String[]{"email", "phoneNumber", "userId", "adiNumber", "approvalStatus"}) {
            assertFalse(listed.get(0).has(privateField), privateField);
        }
        assertFalse(body.contains(ownerEmail));
        assertEquals(1, json(mvc.perform(get("/instructors/public").param("county", "dublin"))
                .andReturn().getResponse().getContentAsString()).size());
        assertEquals(0, json(mvc.perform(get("/instructors/public").param("county", "Cork"))
                .andReturn().getResponse().getContentAsString()).size());
        export("public-instructors-response.json", body);

        response(body(patch("/instructors/{id}/availability", instructorId), "{\"available\":false}"), owner, 200);
        assertEquals(0, json(mvc.perform(get("/instructors/public"))
                .andReturn().getResponse().getContentAsString()).size());
    }

    @Test
    void uploadedPhotoIsStoredOnTheProfileAndPubliclyReadable() throws Exception {
        byte[] png = java.util.Base64.getDecoder().decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==");
        String body = mvc.perform(multipart("/instructors/{id}/profile-picture", instructorId)
                        .file(new org.springframework.mock.web.MockMultipartFile("file", "me.png", "image/png", png))
                        .header("Authorization", "Bearer " + owner))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String path = json(body).get("profilePicture").asText();
        assertTrue(path.startsWith("/uploads/instructors/" + instructorId + "/"), path);
        assertArrayEquals(png, mvc.perform(get(path)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        assertEquals(path, response(get("/instructors/me"), owner, 200).get("profilePicture").asText());
    }

    @Test
    void fullListIsAdministratorOnlyAndIncludesPendingProfiles() throws Exception {
        response(get("/instructors/all"), owner, 403);
        JsonNode all = response(get("/instructors/all"), admin, 200);
        boolean found = false;
        for (JsonNode profile : all) {
            found |= profile.get("instructorId").asLong() == instructorId
                    && "pending".equals(profile.get("approvalStatus").asText());
        }
        assertTrue(found);
        String mine = mvc.perform(get("/instructors/me").header("Authorization", "Bearer " + owner))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertFalse(mine.contains("stripe"));
        export("instructor-response.json", mine);
    }

    @Test
    void paymentStateIsReachableOnlyWithTheServiceToken() throws Exception {
        long lessonId = bookedLesson();
        mvc.perform(get("/internal/payments/lessons/{id}", lessonId)).andExpect(status().isUnauthorized());
        response(get("/internal/payments/lessons/{id}", lessonId), admin, 403);
        mvc.perform(get("/internal/payments/lessons/{id}", lessonId)
                .header("X-Service-Token", SERVICE_TOKEN + "x")).andExpect(status().isUnauthorized());
        // The service token is not a general credential.
        mvc.perform(get("/instructors/{id}", instructorId).header("X-Service-Token", SERVICE_TOKEN))
                .andExpect(status().isUnauthorized());

        JsonNode initial = service(get("/internal/payments/lessons/{id}", lessonId), 200);
        assertEquals("unpaid", initial.get("paymentStatus").asText());
        assertEquals("", initial.get("stripeCheckoutSessionId").asText());
        assertEquals(55.25, initial.get("price").asDouble());

        service(body(patch("/internal/payments/lessons/{id}", lessonId), """
                {"stripeCheckoutSessionId":"cs_test_1","platformFeeAmount":5.53,"instructorPayoutAmount":49.72,
                 "price":0.01,"status":"completed","studentId":1}
                """), 200);
        JsonNode paid = service(body(patch("/internal/payments/lessons/{id}", lessonId),
                "{\"paymentStatus\":\"paid\",\"stripePaymentIntentId\":\"pi_test_1\"}"), 200);
        assertEquals("paid", paid.get("paymentStatus").asText());
        assertEquals("cs_test_1", paid.get("stripeCheckoutSessionId").asText());
        assertEquals("pi_test_1", paid.get("stripePaymentIntentId").asText());
        assertEquals(5.53, paid.get("platformFeeAmount").asDouble());
        assertEquals(55.25, paid.get("price").asDouble());
        assertEquals("pending", paid.get("status").asText());
        export("lesson-payment-response.json", mapper.writeValueAsString(paid));

        service(body(patch("/internal/payments/lessons/{id}", lessonId), "{\"paymentStatus\":\"free\"}"), 422);
        service(body(patch("/internal/payments/lessons/{id}", lessonId), "{\"platformFeeAmount\":-1}"), 422);
        service(body(patch("/internal/payments/lessons/{id}", 999999), "{\"paymentStatus\":\"paid\"}"), 404);
        service(get("/internal/payments/lessons/{id}", 999999), 404);

        // Users see the payment status but never the Stripe references.
        String lesson = mvc.perform(get("/lessons/{id}", lessonId).header("Authorization", "Bearer " + owner))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertEquals("paid", json(lesson).get("paymentStatus").asText());
        assertFalse(lesson.contains("pi_test_1"));
        assertFalse(lesson.contains("cs_test_1"));
    }

    @Test
    void payoutAccountIsStoredForTheInstructorAndFollowsStripeAccountEvents() throws Exception {
        JsonNode initial = service(get("/internal/payments/instructors/{id}", instructorId), 200);
        assertEquals("", initial.get("stripeAccountId").asText());
        assertEquals(ownerEmail, initial.get("email").asText());
        assertFalse(initial.get("chargesEnabled").asBoolean());

        service(body(patch("/internal/payments/instructors/{id}", instructorId),
                "{\"stripeAccountId\":\"acct_test_1\"}"), 200);
        JsonNode event = service(body(patch("/internal/payments/stripe-accounts/{id}", "acct_test_1"), """
                {"stripeAccountId":"acct_hijack","detailsSubmitted":true,"chargesEnabled":true}
                """), 200);
        assertEquals(1, event.get("updated").asInt());
        assertEquals(0, service(body(patch("/internal/payments/stripe-accounts/{id}", "acct_unknown"),
                "{\"chargesEnabled\":true}"), 200).get("updated").asInt());

        JsonNode account = service(get("/internal/payments/instructors/{id}", instructorId), 200);
        assertEquals("acct_test_1", account.get("stripeAccountId").asText());
        assertTrue(account.get("detailsSubmitted").asBoolean());
        assertTrue(account.get("chargesEnabled").asBoolean());
        assertFalse(account.get("payoutsEnabled").asBoolean());
        export("payout-account-response.json", mapper.writeValueAsString(account));

        service(get("/internal/payments/instructors/{id}", 999999), 404);
        service(body(patch("/internal/payments/instructors/{id}", 999999), "{\"chargesEnabled\":true}"), 404);
        String profile = mvc.perform(get("/instructors/{id}", instructorId).header("Authorization", "Bearer " + owner))
                .andReturn().getResponse().getContentAsString();
        assertFalse(profile.contains("acct_test_1"));
    }

    private void approve() throws Exception {
        response(body(patch("/instructors/{id}/approval", instructorId), "{\"approvalStatus\":\"approved\"}"), admin, 200);
    }

    private long bookedLesson() throws Exception {
        approve();
        response(body(post("/pricing/create"), "{\"durationMinutes\":60,\"price\":55.25}"), owner, 200);
        String learner = register("LEARNER", "Lee", "Learner");
        return response(body(post("/lessons/create"), """
                {"instructorId":%d,"scheduledDate":"%s","scheduledTime":"10:00:00",
                 "durationMinutes":60,"lessonType":"lesson"}
                """.formatted(instructorId, LocalDate.now().plusDays(20))), learner, 201).get("lessonId").asLong();
    }

    private String register(String role, String firstName, String lastName) throws Exception {
        String unique = UUID.randomUUID().toString();
        return response(body(post("/auth/register"), """
                {"username":"profile-%s","firstName":"%s","lastName":"%s",
                 "email":"%s@example.test","password":"test-password","role":"%s"}
                """.formatted(unique, firstName, lastName, unique, role)), null, 201).get("token").asText();
    }

    private MockHttpServletRequestBuilder body(MockHttpServletRequestBuilder request, String content) {
        return request.contentType(MediaType.APPLICATION_JSON).content(content);
    }

    private JsonNode service(MockHttpServletRequestBuilder request, int expectedStatus) throws Exception {
        return response(request.header("X-Service-Token", SERVICE_TOKEN), null, expectedStatus);
    }

    private JsonNode response(MockHttpServletRequestBuilder request, String token, int expectedStatus) throws Exception {
        if (token != null) request.header("Authorization", "Bearer " + token);
        String content = mvc.perform(request).andExpect(status().is(expectedStatus)).andReturn().getResponse().getContentAsString();
        return content.isBlank() ? mapper.nullNode() : json(content);
    }

    private JsonNode json(String content) throws Exception {
        return mapper.readTree(content);
    }

    /** Hands real responses to the web client's parser tests (see the client's scripts/test-architecture.ps1). */
    private void export(String name, String content) throws Exception {
        String directory = System.getProperty("lplates.schema.contract.dir");
        if (directory != null && !directory.isBlank()) {
            Files.createDirectories(Path.of(directory));
            Files.writeString(Path.of(directory).resolve(name), content);
        }
    }
}
