package com.dmc.lplates.inbound.controllers;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.LocalDate;
import java.time.LocalTime;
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
import com.dmc.lplates.database.repository.BookingRepositoryHandler;
import com.dmc.lplates.database.repository.InstructorRepositoryHandler;
import com.dmc.lplates.inbound.models.Booking;

@SpringBootTest
@AutoConfigureMockMvc
class BookingApiContractTest {
    private static final Path DATABASE = databasePath();

    private static Path databasePath() {
        try {
            Path directory = Path.of("target", "booking-contract-data");
            Files.createDirectories(directory);
            return directory.resolve("api-" + UUID.randomUUID() + ".db").toAbsolutePath();
        } catch (java.io.IOException error) {
            throw new IllegalStateException(error);
        }
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("app.database.url", () -> "jdbc:sqlite:" + DATABASE);
        properties.add("mockdata.enabled", () -> false);
    }

    @AfterAll
    static void cleanup() throws Exception {
        Files.deleteIfExists(DATABASE);
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired BookingRepositoryHandler repository;
    @Autowired InstructorRepositoryHandler instructors;

    private String learner;
    private String stranger;
    private String instructor;
    private String admin;
    private long studentId;
    private long instructorId;
    private long instructorUserId;
    private String studentEmail;
    private String instructorEmail;
    private final LocalDate date = LocalDate.now().plusDays(20);

    @BeforeEach
    void accounts() throws Exception {
        sql("DELETE FROM bookings_edtprogress");
        sql("DELETE FROM bookings_lesson");
        admin = json(mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"admin\",\"password\":\"admin123\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("token").asText();
        learner = register("LEARNER");
        stranger = register("LEARNER");
        instructor = register("INSTRUCTOR");
        JsonNode student = response(get("/users/me"), learner, 200);
        studentId = student.get("id").asLong();
        studentEmail = student.get("email").asText();
        JsonNode teacher = response(get("/users/me"), instructor, 200);
        instructorUserId = teacher.get("id").asLong();
        instructorEmail = teacher.get("email").asText();
        JsonNode profile = response(post("/instructors/create").contentType(MediaType.APPLICATION_JSON).content("""
                {"firstName":"Pat","lastName":"Teacher","email":"teacher@example.test",
                 "phoneNumber":"+3531234567","county":"Dublin","areasCovered":"",
                 "adaptedVehicleTypes":"","disabilityExperience":""}
                """), instructor, 201);
        instructorId = profile.get("instructorId").asLong();
        response(patch("/instructors/{id}/approval", instructorId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"approvalStatus\":\"approved\"}"), admin, 200);
        response(post("/pricing/create").contentType(MediaType.APPLICATION_JSON)
                .content("{\"durationMinutes\":60,\"price\":55.25}"), instructor, 200);
    }

    @Test
    void exportsActualAuthorizedBookingResponseWhenContractDirectoryIsConfigured() throws Exception {
        String directory = System.getProperty("lplates.schema.contract.dir");
        if (directory == null || directory.isBlank()) {
            return;
        }
        long lessonId = create(10, "lesson", "").get("lessonId").asLong();
        String body = mvc.perform(get("/lessons/{id}", lessonId)
                        .header("Authorization", "Bearer " + learner))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.student.id").value(studentId))
                .andExpect(jsonPath("$.instructorId").value(instructorId))
                .andExpect(jsonPath("$.price").value(55.25))
                .andExpect(jsonPath("$.currency").value("EUR"))
                .andReturn().getResponse().getContentAsString();
        assertFalse(json(body).has("token"));
        Path destination = Path.of(directory).resolve("booking-response.json");
        Files.createDirectories(destination.toAbsolutePath().getParent());
        Files.writeString(destination, body);
        assertEquals(json(body), json(Files.readString(destination)));
    }

    @Test
    void createAndAuthorizedReadsExposeCanonicalReadOnlyContactsAndServerTrustedFields() throws Exception {
        JsonNode created = create(10, "lesson", """
                ,"studentId":999999,"lessonId":999999,"status":"completed","paymentStatus":"paid",
                "price":0.01,"currency":"USD","edtCompleted":true,"cancellationReason":"forged",
                "createdAt":"2000-01-01T00:00:00.000+00:00","updatedAt":"2000-01-01T00:00:00.000+00:00",
                "student":{"id":999999,"email":"forged@example.test"},"instructorEmail":"forged@example.test"
                """);
        long id = created.get("lessonId").asLong();
        assertNotEquals(999999, id);
        assertEquals(studentId, created.get("studentId").asLong());
        assertEquals(studentId, created.path("student").path("id").asLong());
        assertEquals("Casey", created.path("student").path("firstName").asText());
        assertEquals("Learner", created.path("student").path("lastName").asText());
        assertEquals(studentEmail, created.path("student").path("email").asText());
        // The profile request tried to name itself "Pat Teacher"; names and email come from the account.
        assertEquals("Casey Learner", created.get("instructorName").asText());
        assertEquals(instructorEmail, created.get("instructorEmail").asText());
        assertEquals("+3531234567", created.get("instructorPhone").asText());
        assertEquals(instructorId, created.get("instructorId").asLong());
        assertEquals("pending", created.get("status").asText());
        assertEquals("unpaid", created.get("paymentStatus").asText());
        assertEquals(55.25, created.get("price").asDouble());
        assertEquals("EUR", created.get("currency").asText());
        assertFalse(created.get("edtCompleted").asBoolean());
        assertEquals("", created.get("cancellationReason").asText());
        assertFalse(created.get("createdAt").asText().startsWith("2000"));
        assertFalse(created.get("updatedAt").asText().startsWith("2000"));
        assertFalse(created.has("revision"));
        for (String token : new String[]{learner, instructor, admin}) {
            assertEquals(studentEmail, response(get("/lessons/{id}", id), token, 200)
                    .path("student").path("email").asText());
        }
        assertEquals(studentEmail, response(get("/instructors/{id}/lessons", instructorId), instructor, 200)
                .path("lessons").path(0).path("student").path("email").asText());
        assertEquals(studentEmail, response(get("/users/me/profile"), learner, 200)
                .path("bookings").path(0).path("student").path("email").asText());
        response(get("/instructors/{id}/lessons", instructorId), stranger, 403);
        response(get("/users/{id}/profile", studentId), stranger, 403);
        response(get("/lessons/{id}", id), stranger, 403);
        response(get("/lessons/student/{id}", studentId), stranger, 403);
        response(get("/lessons/instructor/{id}", instructorId), stranger, 403);
        response(get("/lessons/"), stranger, 403);
        response(get("/lessons/pending"), stranger, 403);
        mvc.perform(get("/lessons/{id}", id)).andExpect(status().isUnauthorized());
    }

    @Test
    void unknownInstructorIdentityCannotExposeLessonsOrBeBooked() throws Exception {
        long strangerId = response(get("/users/me"), stranger, 200).get("id").asLong();
        Booking shadowLesson = new Booking();
        shadowLesson.setInstructorId(-instructorId);
        shadowLesson.setStudentId(strangerId);
        shadowLesson.setScheduledDate(date);
        shadowLesson.setScheduledTime(LocalTime.of(10, 0));
        shadowLesson.setDurationMinutes(60);
        shadowLesson.setStatus("pending");
        repository.insertRecord(shadowLesson);
        assertEquals(0, response(get("/lessons/me"), learner, 200).size());
        response(get("/lessons/{id}", shadowLesson.getLessonId()), learner, 403);
        response(get("/lessons/{id}", shadowLesson.getLessonId()), admin, 404);
        response(post("/lessons/create").contentType(MediaType.APPLICATION_JSON)
                .content(createBody(12, "lesson", "").replace("\"instructorId\":" + instructorId,
                        "\"instructorId\":" + (-instructorId))), learner, 404);
        assertNull(instructors.getInstructorByUserId(studentId));
        assertNull(instructors.getInstructorById(-instructorId));
    }

    @Test
    void allFiveEmptyListsAreHttp200Arrays() throws Exception {
        for (String path : new String[]{"/lessons/", "/lessons/pending", "/lessons/me"}) {
            assertEquals(0, response(get(path), admin, 200).size());
        }
        assertEquals(0, response(get("/lessons/me"), learner, 200).size());
        assertEquals(0, response(get("/lessons/me"), instructor, 200).size());
        assertEquals(0, response(get("/lessons/student/{id}", studentId), learner, 200).size());
        assertEquals(0, response(get("/lessons/instructor/{id}", instructorId), instructor, 200).size());
    }

    @Test
    void instructorInLearnerModeBooksAsSelfAndMeUnionsBothRolesWithoutExtraAuthority() throws Exception {
        long teachingLessonId = create(10, "lesson", "").get("lessonId").asLong();
        String otherInstructor = register("INSTRUCTOR");
        JsonNode otherProfile = response(post("/instructors/create").contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"firstName":"Other","lastName":"Teacher","email":"other-teacher@example.test",
                         "county":"Dublin","areasCovered":"","adaptedVehicleTypes":"","disabilityExperience":""}
                        """), otherInstructor, 201);
        long otherInstructorId = otherProfile.get("instructorId").asLong();
        response(patch("/instructors/{id}/approval", otherInstructorId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"approvalStatus\":\"approved\"}"), admin, 200);
        assertTrue(response(get("/instructors/{id}", otherInstructorId), instructor, 200).get("available").asBoolean());
        response(post("/pricing/create").contentType(MediaType.APPLICATION_JSON)
                .content("{\"durationMinutes\":60,\"price\":42.50}"), otherInstructor, 200);
        var request = mapper.createObjectNode();
        request.put("instructorId", otherInstructorId);
        request.put("studentId", studentId);
        request.put("scheduledDate", date.toString());
        request.put("scheduledTime", "12:00:00");
        request.put("durationMinutes", 60);
        request.put("lessonType", "lesson");
        String body = mapper.writeValueAsString(request);
        mvc.perform(post("/lessons/create").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        JsonNode created = response(post("/lessons/create").contentType(MediaType.APPLICATION_JSON).content(body), instructor, 201);
        long learningLessonId = created.get("lessonId").asLong();
        assertEquals(instructorUserId, created.get("studentId").asLong());
        assertEquals(instructorUserId, created.path("student").path("id").asLong());
        assertEquals(otherInstructorId, created.get("instructorId").asLong());
        assertEquals(42.50, created.get("price").asDouble());
        JsonNode mine = response(get("/lessons/me"), instructor, 200);
        assertEquals(2, mine.size());
        java.util.Set<Long> ids = new java.util.HashSet<>();
        mine.forEach(lesson -> ids.add(lesson.get("lessonId").asLong()));
        assertEquals(java.util.Set.of(teachingLessonId, learningLessonId), ids);
        assertEquals(1, response(get("/lessons/me"), otherInstructor, 200).size());
        assertEquals(1, response(get("/lessons/me"), learner, 200).size());
        response(post("/lessons/confirm/{id}", learningLessonId), instructor, 403);
        response(post("/lessons/{id}/decline", learningLessonId), instructor, 403);
        response(post("/lessons/{id}/complete", learningLessonId), instructor, 403);
        response(put("/lessons/update/{id}", learningLessonId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"notes\":\"Not my instructor authority\"}"), instructor, 403);
        response(reschedule(learningLessonId, 14, "Learner plans"), instructor, 200);
        response(post("/lessons/{id}/cancel", learningLessonId), instructor, 200);
    }

    @Test
    void meUnionsCanonicalLearnerAndOwnedInstructorLessonsWithoutDuplicates() throws Exception {
        JsonNode first = create(10, "lesson", "");
        Booking self = repository.getBookingById(first.get("lessonId").asLong());
        self.setLessonId(null);
        self.setStudentId(instructorUserId);
        self.setScheduledTime(LocalTime.NOON);
        repository.insertRecord(self);
        assertEquals(2, response(get("/lessons/me"), instructor, 200).size());
        assertEquals(1, response(get("/lessons/me"), learner, 200).size());
        assertEquals(0, response(get("/lessons/me"), stranger, 200).size());
        assertEquals(2, response(get("/lessons/me"), admin, 200).size());
    }

    @Test
    void instructorLifecycleRequiresAssignedInstructorAndPendingThenConfirmedStates() throws Exception {
        long id = create(10, "edt", ",\"edtModule\":\"edt_03\"").get("lessonId").asLong();
        response(post("/lessons/{id}/complete", id), instructor, 409);
        response(post("/lessons/confirm/{id}", id), learner, 403);
        response(post("/lessons/confirm/{id}", id), stranger, 403);
        response(post("/lessons/{id}/decline", id), learner, 403);
        response(post("/lessons/{id}/complete", id), learner, 403);
        JsonNode confirmed = response(post("/lessons/confirm/{id}", id), instructor, 200);
        assertEquals("confirmed", confirmed.get("status").asText());
        assertEquals("awaiting", confirmed.get("paymentStatus").asText());
        response(post("/lessons/confirm/{id}", id), instructor, 409);
        response(post("/lessons/{id}/decline", id), instructor, 409);
        JsonNode completed = response(post("/lessons/{id}/complete", id).contentType(MediaType.APPLICATION_JSON)
                .content("{\"edtModuleNumber\":3,\"edtNote\":\"provenance\"}"), instructor, 200);
        assertEquals("completed", completed.path("lesson").path("status").asText());
        assertTrue(completed.path("lesson").path("edtCompleted").asBoolean());
        assertEquals(studentEmail, completed.path("lesson").path("student").path("email").asText());
        assertEquals(instructorId, completed.path("edtProgress").path("loggedByInstructorId").asLong());
        assertEquals(id, completed.path("edtProgress").path("lessonId").asLong());
        response(post("/lessons/{id}/complete", id), instructor, 409);
        response(post("/lessons/{id}/cancel", id), learner, 409);
        response(reschedule(id, 14, null), learner, 409);
        response(put("/lessons/update/{id}", id).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"pending\"}"), instructor, 409);
    }

    @Test
    void learnerReschedulePreservesBookingStateAndAppendsOnlySuppliedReason() throws Exception {
        JsonNode created = create(10, "edt", ",\"notes\":\"original\",\"edtModule\":\"edt_03\"");
        long id = created.get("lessonId").asLong();
        response(reschedule(id, 12, "traffic"), stranger, 403);
        response(reschedule(id, 12, "traffic"), instructor, 403);
        JsonNode moved = response(reschedule(id, 12, "traffic"), learner, 200);
        assertEquals("12:00:00", moved.get("scheduledTime").asText());
        assertEquals("original\nReschedule reason: traffic", moved.get("notes").asText());
        for (String field : new String[]{"studentId", "instructorId", "durationMinutes", "lessonType", "price",
                "currency", "status", "paymentStatus", "edtModule", "edtCompleted", "createdAt"}) {
            assertEquals(created.get(field), moved.get(field), field);
        }
        JsonNode adminMoved = response(reschedule(id, 14, null), admin, 200);
        assertEquals(moved.get("notes"), adminMoved.get("notes"));
        response(post("/lessons/{id}/reschedule", id).contentType(MediaType.APPLICATION_JSON)
                .content("{\"scheduledDate\":\"2000-01-01\",\"scheduledTime\":\"10:00:00\"}"), learner, 422);
        response(post("/lessons/{id}/reschedule", id).contentType(MediaType.APPLICATION_JSON).content("{}"), learner, 422);
        response(post("/lessons/{id}/reschedule", id).contentType(MediaType.APPLICATION_JSON)
                .content("{\"scheduledDate\":\"bad-date\",\"scheduledTime\":\"10:00:00\"}"), learner, 400);
        JsonNode cancelled = response(post("/lessons/{id}/cancel", id).contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"plans changed\",\"paymentStatus\":\"refunded\",\"studentId\":999999}"), learner, 200);
        assertEquals("cancelled", cancelled.get("status").asText());
        assertEquals("plans changed", cancelled.get("cancellationReason").asText());
        assertEquals("unpaid", cancelled.get("paymentStatus").asText());
        assertEquals(studentId, cancelled.get("studentId").asLong());
        response(post("/lessons/{id}/cancel", id), learner, 409);
        response(post("/lessons/confirm/{id}", id), instructor, 409);
    }

    @Test
    void overlapDetectionIncludesCrossMidnightAndAllowsAdjacentReservations() throws Exception {
        long first = create(10, "lesson", "").get("lessonId").asLong();
        long second = create(12, "lesson", "").get("lessonId").asLong();
        response(reschedule(second, 10, null), learner, 409);
        response(post("/lessons/create").contentType(MediaType.APPLICATION_JSON)
                .content(createBody(10, "lesson", "")), learner, 409);
        create(11, "lesson", "");
        response(reschedule(first, 23, null), learner, 200);
        response(post("/lessons/{id}/reschedule", second).contentType(MediaType.APPLICATION_JSON)
                .content("{\"scheduledDate\":\"" + date.plusDays(1) + "\",\"scheduledTime\":\"00:00:00\"}"), learner, 200);
        response(post("/lessons/{id}/reschedule", second).contentType(MediaType.APPLICATION_JSON)
                .content("{\"scheduledDate\":\"" + date + "\",\"scheduledTime\":\"23:30:00\"}"), learner, 409);
    }

    @Test
    void paidCancellationAndDeclineRequireRefundAndPreservePaymentFields() throws Exception {
        long id = create(10, "lesson", "").get("lessonId").asLong();
        sql("UPDATE bookings_lesson SET payment_status = 'paid', stripe_payment_intent_id = 'pi_keep' WHERE id = " + id);
        response(post("/lessons/{id}/cancel", id), learner, 409);
        response(post("/lessons/{id}/cancel", id), instructor, 409);
        response(post("/lessons/{id}/cancel", id), admin, 409);
        response(post("/lessons/{id}/decline", id), instructor, 409);
        JsonNode confirmed = response(post("/lessons/confirm/{id}", id), instructor, 200);
        assertEquals("paid", confirmed.get("paymentStatus").asText());
        sql("UPDATE bookings_lesson SET payment_status = 'refund_pending' WHERE id = " + id);
        JsonNode cancelled = response(post("/lessons/{id}/cancel", id), learner, 200);
        assertEquals("refund_pending", cancelled.get("paymentStatus").asText());
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + DATABASE);
             var statement = connection.createStatement();
             var rs = statement.executeQuery("SELECT stripe_payment_intent_id FROM bookings_lesson WHERE id = " + id)) {
            assertTrue(rs.next());
            assertEquals("pi_keep", rs.getString(1));
        }
        long declined = create(12, "lesson", "").get("lessonId").asLong();
        sql("UPDATE bookings_lesson SET payment_status = 'refunded' WHERE id = " + declined);
        JsonNode response = response(post("/lessons/{id}/decline", declined).contentType(MediaType.APPLICATION_JSON)
                .content("{\"reason\":\"not available\"}"), instructor, 200);
        assertEquals("cancelled", response.get("status").asText());
        assertEquals("refunded", response.get("paymentStatus").asText());
        assertEquals("not available", response.get("cancellationReason").asText());
    }

    @Test
    void genericUpdateOnlyChangesNotesAndCannotBypassDedicatedActionsOrRefundSafety() throws Exception {
        long id = create(10, "lesson", "").get("lessonId").asLong();
        for (String payload : new String[]{
                "{\"status\":\"completed\"}", "{\"status\":\"cancelled\"}", "{\"status\":\"confirmed\"}",
                "{\"studentId\":999999}", "{\"instructorId\":999999}", "{\"edtCompleted\":true}",
                "{\"edtModule\":\"edt_03\"}", "{\"lessonType\":\"edt\"}", "{\"paymentStatus\":\"refunded\"}",
                "{\"price\":1}", "{\"durationMinutes\":120}", "{\"scheduledTime\":\"12:00:00\"}",
                "{\"cancellationReason\":\"bypass\"}"}) {
            response(put("/lessons/update/{id}", id).contentType(MediaType.APPLICATION_JSON).content(payload), instructor, 409);
        }
        response(put("/lessons/update/{id}", id).contentType(MediaType.APPLICATION_JSON).content("{\"notes\":\"hello\"}"), learner, 403);
        JsonNode updated = response(put("/lessons/update/{id}", id).contentType(MediaType.APPLICATION_JSON)
                .content("{\"notes\":\"hello\"}"), instructor, 200);
        assertEquals("hello", updated.get("notes").asText());
        assertEquals("pending", updated.get("status").asText());
        assertEquals(55.25, updated.get("price").asDouble());
        sql("UPDATE bookings_lesson SET payment_status = 'paid' WHERE id = " + id);
        response(put("/lessons/update/{id}", id).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"cancelled\"}"), instructor, 409);
    }

    @Test
    void archivedIdentitiesRemainHistoricalContactsButCannotReceiveNewReservations() throws Exception {
        long id = create(10, "lesson", "").get("lessonId").asLong();
        response(delete("/instructors/{id}", instructorId), instructor, 204);
        response(delete("/users/{id}", studentId), admin, 204);
        JsonNode historical = response(get("/lessons/{id}", id), instructor, 200);
        assertEquals(studentEmail, historical.path("student").path("email").asText());
        assertEquals(instructorEmail, historical.get("instructorEmail").asText());
        assertEquals(1, response(get("/lessons/me"), instructor, 200).size());
        assertEquals(1, response(get("/lessons/instructor/{id}", instructorId), instructor, 200).size());
        response(post("/lessons/create").contentType(MediaType.APPLICATION_JSON)
                .content(createBody(12, "lesson", "")), stranger, 404);
    }

    @Test
    void unavailableOrUnapprovedInstructorCannotReceiveBookings() throws Exception {
        response(patch("/instructors/{id}/availability", instructorId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"available\":false}"), instructor, 200);
        response(post("/lessons/create").contentType(MediaType.APPLICATION_JSON)
                .content(createBody(10, "lesson", "")), learner, 409);
        response(patch("/instructors/{id}/availability", instructorId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"available\":true}"), instructor, 200);
        response(patch("/instructors/{id}/approval", instructorId).contentType(MediaType.APPLICATION_JSON)
                .content("{\"approvalStatus\":\"pending\"}"), admin, 200);
        response(post("/lessons/create").contentType(MediaType.APPLICATION_JSON)
                .content(createBody(10, "lesson", "")), learner, 409);
    }

    @Test
    void legacyNegativeTierAndTestCarHireQuotesNeverCreateNegativeBookings() throws Exception {
        sql("UPDATE bookings_instructorpricing SET price = -5 WHERE instructor_id = " + instructorId);
        response(post("/lessons/create").contentType(MediaType.APPLICATION_JSON)
                .content(createBody(10, "lesson", "")), learner, 409);
        assertTrue(repository.getLessonsByStudentId(studentId).isEmpty());
        sql("UPDATE bookings_instructorpricing SET price = 0 WHERE instructor_id = " + instructorId);
        assertEquals(0, create(10, "lesson", "").get("price").decimalValue().signum());
        sql("UPDATE accounts_instructor SET offers_test_car_hire = 1, test_car_hire_price = -25 WHERE id = " + instructorId);
        response(post("/lessons/create").contentType(MediaType.APPLICATION_JSON)
                .content(createBody(12, "test_car_hire", "")), learner, 409);
        assertEquals(1, repository.getLessonsByStudentId(studentId).size());
        sql("UPDATE accounts_instructor SET test_car_hire_price = 75.25 WHERE id = " + instructorId);
        JsonNode hire = create(12, "test_car_hire", "");
        assertEquals(75.25, hire.get("price").asDouble());
        assertEquals("EUR", hire.get("currency").asText());
        assertEquals("pending", hire.get("status").asText());
        assertEquals("unpaid", hire.get("paymentStatus").asText());
    }

    @Test
    void submittedReviewCanBeEditedOnlyByLearnerOwnerOrAdminWithoutChangingIdentity() throws Exception {
        long lessonId = create(10, "lesson", "").get("lessonId").asLong();
        response(post("/lessons/confirm/{id}", lessonId), instructor, 200);
        response(post("/lessons/{id}/complete", lessonId), instructor, 200);
        response(get("/feedback/lesson/{id}", lessonId), learner, 404);
        JsonNode created = response(post("/feedback/create").contentType(MediaType.APPLICATION_JSON)
                .content("{\"lessonId\":" + lessonId + ",\"authorId\":999999,\"rating\":4,\"comment\":\"Original\"}"), learner, 200);
        long id = created.get("feedbackId").asLong();
        assertEquals(id, created.get("id").asLong());
        assertEquals(studentId, created.get("authorId").asLong());
        assertEquals(lessonId, created.get("lessonId").asLong());
        assertEquals(id, response(get("/feedback/lesson/{id}", lessonId), learner, 200).get("feedbackId").asLong());
        response(put("/feedback/{id}", id).contentType(MediaType.APPLICATION_JSON)
                .content("{\"rating\":5,\"comment\":\"Edit\"}"), stranger, 403);
        response(put("/feedback/{id}", id).contentType(MediaType.APPLICATION_JSON)
                .content("{\"rating\":5,\"comment\":\"Edit\"}"), instructor, 403);
        JsonNode edited = response(put("/feedback/{id}", id).contentType(MediaType.APPLICATION_JSON)
                .content("{\"rating\":5,\"comment\":\"Edited\",\"lessonId\":999999,\"authorId\":999999,"
                        + "\"feedbackId\":999999,\"createdAt\":\"2000-01-01T00:00:00Z\"}"), learner, 200);
        for (String field : new String[]{"feedbackId", "id", "lessonId", "authorId", "createdAt"}) {
            assertEquals(created.get(field), edited.get(field), field);
        }
        assertEquals(5, edited.get("rating").asInt());
        assertEquals("Edited", edited.get("comment").asText());
        JsonNode adminEdited = response(put("/feedback/{id}", id).contentType(MediaType.APPLICATION_JSON)
                .content("{\"rating\":3,\"comment\":\"Admin edit\"}"), admin, 200);
        assertEquals(studentId, adminEdited.get("authorId").asLong());
        assertEquals(created.get("createdAt"), adminEdited.get("createdAt"));
        response(post("/feedback/create").contentType(MediaType.APPLICATION_JSON)
                .content("{\"lessonId\":" + lessonId + ",\"rating\":5}"), learner, 409);
        response(put("/feedback/999999").contentType(MediaType.APPLICATION_JSON)
                .content("{\"rating\":5,\"comment\":\"Missing\"}"), learner, 404);
        response(get("/feedback/lesson/{id}", lessonId), stranger, 403);
    }

    @Test
    void feedbackEditValidatesRatingAndCompletedLessonWithoutDuplicateCreateValidation() throws Exception {
        long lessonId = create(10, "lesson", "").get("lessonId").asLong();
        response(post("/feedback/create").contentType(MediaType.APPLICATION_JSON)
                .content("{\"lessonId\":" + lessonId + ",\"rating\":5}"), learner, 409);
        response(post("/lessons/confirm/{id}", lessonId), instructor, 200);
        response(post("/lessons/{id}/complete", lessonId), instructor, 200);
        long id = response(post("/feedback/create").contentType(MediaType.APPLICATION_JSON)
                .content("{\"lessonId\":" + lessonId + ",\"rating\":4,\"comment\":\"Original\"}"), learner, 200)
                .get("feedbackId").asLong();
        for (String body : new String[]{"{\"rating\":0}", "{\"rating\":6}", "{\"comment\":\"Missing rating\"}"}) {
            response(put("/feedback/{id}", id).contentType(MediaType.APPLICATION_JSON).content(body), learner, 422);
        }
        response(put("/feedback/{id}", id).contentType(MediaType.APPLICATION_JSON)
                .content("{\"rating\":1,\"comment\":\"Valid edit\"}"), learner, 200);
        sql("UPDATE bookings_lesson SET status = 'pending' WHERE id = " + lessonId);
        response(put("/feedback/{id}", id).contentType(MediaType.APPLICATION_JSON)
                .content("{\"rating\":5,\"comment\":\"Cannot change\"}"), learner, 409);
        assertEquals(1, repository.getFeedbackById(id).getRating());
    }

    @Test
    void checkedInOpenapiDescribesTheBookingContract() throws Exception {
        try (var stream = Files.newInputStream(Path.of("openapi.yaml"))) {
            java.util.Map<?, ?> document = new org.yaml.snakeyaml.Yaml().load(stream);
            java.util.Map<?, ?> paths = (java.util.Map<?, ?>) document.get("paths");
            for (String path : new String[]{"/lessons/", "/lessons/pending", "/lessons/me",
                    "/lessons/student/{studentId}", "/lessons/instructor/{instructorId}"}) {
                var operation = (java.util.Map<?, ?>) ((java.util.Map<?, ?>) paths.get(path)).get("get");
                var responses = (java.util.Map<?, ?>) operation.get("responses");
                assertTrue(responses.containsKey("200"));
                assertFalse(responses.containsKey("204"));
            }
            for (String action : new String[]{"reschedule", "cancel", "decline"}) {
                assertTrue(paths.containsKey("/lessons/{lessonId}/" + action));
            }
            var create = (java.util.Map<?, ?>) ((java.util.Map<?, ?>) paths.get("/lessons/create")).get("post");
            assertTrue(((java.util.Map<?, ?>) create.get("responses")).containsKey("201"));
        }
    }

    @Test
    void missingCanonicalIdentityIsAnErrorNotAnEmptyContact() throws Exception {
        long id = create(10, "lesson", "").get("lessonId").asLong();
        sql("UPDATE bookings_lesson SET student_id = 999999 WHERE id = " + id);
        JsonNode failure = response(get("/lessons/{id}", id), admin, 404);
        assertTrue(failure.get("message").asText().contains("canonical API"));
        assertFalse(failure.has("student"));
        response(get("/lessons/me"), instructor, 404);
        response(post("/lessons/confirm/{id}", id), instructor, 404);
        response(post("/lessons/{id}/cancel", id), instructor, 404);
        assertEquals("pending", repository.getBookingById(id).getStatus());
        response(get("/lessons/{id}", id), stranger, 403);
        sql("UPDATE bookings_lesson SET student_id = " + studentId + ", instructor_id = 999999 WHERE id = " + id);
        response(get("/lessons/{id}", id), learner, 404);
    }

    private JsonNode create(int hour, String type, String extra) throws Exception {
        return response(post("/lessons/create").contentType(MediaType.APPLICATION_JSON)
                .content(createBody(hour, type, extra)), learner, 201);
    }

    private String createBody(int hour, String type, String extra) {
        return """
                {"instructorId":%d,"scheduledDate":"%s","scheduledTime":"%02d:00:00",
                 "durationMinutes":60,"lessonType":"%s"%s}
                """.formatted(instructorId, date, hour, type, extra);
    }

    private MockHttpServletRequestBuilder reschedule(long id, int hour, String reason) throws Exception {
        var body = mapper.createObjectNode();
        body.put("scheduledDate", date.toString());
        body.put("scheduledTime", "%02d:00:00".formatted(hour));
        if (reason != null) body.put("reason", reason);
        return post("/lessons/{id}/reschedule", id).contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body));
    }

    private String register(String role) throws Exception {
        String unique = UUID.randomUUID().toString();
        return response(post("/auth/register").contentType(MediaType.APPLICATION_JSON).content("""
                {"username":"booking-%s","firstName":"Casey","lastName":"Learner",
                 "email":"%s@example.test","password":"test-password","role":"%s"}
                """.formatted(unique, unique, role)), null, 201).get("token").asText();
    }

    private JsonNode response(MockHttpServletRequestBuilder request, String token, int expectedStatus) throws Exception {
        if (token != null) request.header("Authorization", "Bearer " + token);
        String content = mvc.perform(request).andExpect(status().is(expectedStatus)).andReturn().getResponse().getContentAsString();
        return content.isBlank() ? mapper.nullNode() : json(content);
    }

    private JsonNode json(String content) throws Exception {
        return mapper.readTree(content);
    }

    private void sql(String sql) throws Exception {
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + DATABASE);
             var statement = connection.createStatement()) {
            statement.executeUpdate(sql);
        }
    }
}
