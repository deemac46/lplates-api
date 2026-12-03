package com.dmc.lplates.inbound.controllers;

import java.util.UUID;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterAll;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.dmc.lplates.inbound.models.Instructor;
import com.dmc.lplates.service.InstructorsServiceImpl;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
class SecurityContractTest {
    private static final Path DATABASE = Path.of(
            System.getProperty("java.io.tmpdir"), "lplates-security-" + UUID.randomUUID() + ".db");

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry properties) {
        properties.add("app.database.url", () -> "jdbc:sqlite:" + DATABASE);
        properties.add("app.cors.allowed-origin-patterns", () -> "http://localhost:[*], http://127.0.0.1:[*]");
    }

    @AfterAll
    static void cleanup() throws Exception {
        Files.deleteIfExists(DATABASE);
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @MockBean
    private InstructorsServiceImpl instructorsService;

    @Test
    void protectedEndpointReturnsStructuredUnauthorizedResponse() throws Exception {
        mockMvc.perform(get("/lessons/1"))
                .andExpect(status().isUnauthorized())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value(401))
                .andExpect(jsonPath("$.error").value("Unauthorized"));
    }

    @Test
    void localBrowserPreviewMayCallTheApiButOtherOriginsAndPaymentEndpointsMayNot() throws Exception {
        String preview = "http://localhost:8081";
        // Preflight for an authenticated call, sent by the browser without a token.
        mockMvc.perform(options("/lessons/me").header("Origin", preview)
                        .header("Access-Control-Request-Method", "GET")
                        .header("Access-Control-Request-Headers", "authorization"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", preview))
                .andExpect(header().string("Access-Control-Allow-Headers", "authorization"));
        mockMvc.perform(get("/instructors/public").header("Origin", preview))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", preview));
        // An error must be readable by the page too, or the app cannot show why it failed.
        mockMvc.perform(get("/lessons/me").header("Origin", "http://127.0.0.1:19006"))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://127.0.0.1:19006"));

        mockMvc.perform(get("/instructors/public").header("Origin", "https://elsewhere.example"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
        mockMvc.perform(get("/instructors/public").header("Origin", "http://localhost.elsewhere.example:8081"))
                .andExpect(status().isForbidden());
        mockMvc.perform(options("/internal/payments/lessons/1").header("Origin", preview)
                        .header("Access-Control-Request-Method", "PATCH"))
                .andExpect(status().isForbidden())
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));

        // Phones and the Django server send no Origin header and are unaffected.
        mockMvc.perform(get("/instructors/public")).andExpect(status().isOk());
    }

    @Test
    void publicRegistrationCannotCreateAdministrator() throws Exception {
        mockMvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"attacker","email":"attacker@example.com","password":"secret123","role":"ADMIN"}
                                """))
                .andExpect(status().isForbidden())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value(403))
                .andExpect(jsonPath("$.message").value(
                        "Administrator accounts cannot be created through public registration"));
    }

    @Test
    void administratorCanGetAllUsersWithoutTrailingSlash() throws Exception {
        MvcResult login = mockMvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"admin","password":"admin123"}
                                """))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode response = objectMapper.readTree(login.getResponse().getContentAsString());

        mockMvc.perform(get("/users")
                        .header("Authorization", "Bearer " + response.get("token").asText()))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON));
    }

    @Test
    void administratorCanArchiveUserWithoutDeletingTheRecord() throws Exception {
        String unique = UUID.randomUUID().toString();
        MvcResult registration = mockMvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"learner-%s","email":"%s@example.com","password":"secret123"}
                                """.formatted(unique, unique)))
                .andExpect(status().isCreated())
                .andReturn();
        long userId = objectMapper.readTree(registration.getResponse().getContentAsString())
                .get("userId").asLong();

        MvcResult login = mockMvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"admin","password":"admin123"}
                                """))
                .andExpect(status().isOk())
                .andReturn();
        String adminToken = objectMapper.readTree(login.getResponse().getContentAsString())
                .get("token").asText();

        mockMvc.perform(delete("/users/{id}", userId)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/users/{id}", userId)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false));

        mockMvc.perform(delete("/users/{id}", userId)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void registeredInstructorCanCreateInstructorProfile() throws Exception {
        String unique = UUID.randomUUID().toString();
        MvcResult registration = mockMvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"instructor-%s","email":"%s@example.com","password":"secret123","role":"INSTRUCTOR"}
                                """.formatted(unique, unique)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.role").value("INSTRUCTOR"))
                .andReturn();

        JsonNode response = objectMapper.readTree(registration.getResponse().getContentAsString());
        String token = response.get("token").asText();
        Instructor created = new Instructor();
        created.setInstructorId(1L);
        when(instructorsService.createInstructor(any(Instructor.class))).thenReturn(created);

        mockMvc.perform(post("/instructors/create")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "firstName":"Test","lastName":"Instructor","email":"%s@example.com",
                                  "adiNumber":"ADI-%s","approvalStatus":"pending","gender":"other",
                                  "phoneNumber":"0851234567","transmission":"manual","yearsExperience":1,
                                  "rating":0,"carMake":"Toyota","carModel":"Corolla","locations":["Dublin"],
                                  "areasCovered":"Dublin","adaptedVehicleTypes":"None",
                                  "disabilityExperience":"None","description":"Test profile",
                                  "reviewsCount":0,"agreeTerms":true,"available":true,"offersTestCarHire":false
                                }
                                """.formatted(unique, unique)))
                .andExpect(status().isCreated());
    }
}