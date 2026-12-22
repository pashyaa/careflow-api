package com.careflow.serviceops.api;

import com.careflow.serviceops.support.AbstractPostgresIntegrationTest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.context.WebApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

/** BUG-310 / CF-204: pins the Problem Details shape for malformed JSON, bad enums and bad UUIDs. */
class ProblemDetailsShapeIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String SITE_ID = "10000000-0000-0000-0000-000000000001";
    private static final String TECH_1 = "30000000-0000-0000-0000-000000000001";
    private static final String NEW_WORK_ORDER = "40000000-0000-0000-0000-000000000003"; // NEW, version 0
    private static final String INVALID_REQUEST = "https://careflow.local/problems/invalid-request";
    private static final String VALIDATION_ERROR = "https://careflow.local/problems/validation-error";

    @Autowired WebApplicationContext context;
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    private MockMvc mvc;
    private String token;

    @BeforeEach
    void setUp() throws Exception {
        mvc = webAppContextSetup(context).apply(springSecurity()).build();
        MvcResult login = mvc.perform(post("/api/v1/auth/login")
                .contentType("application/json")
                .content("{\"email\":\"planner.pat@careflow.local\",\"password\":\"Planner#2026\"}")).andReturn();
        token = json.readTree(login.getResponse().getContentAsString()).get("token").asText();
    }

    // ---- helpers -------------------------------------------------------------------------

    private MvcResult call(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request.header("Authorization", "Bearer " + token)).andReturn();
    }

    private JsonNode body(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString());
    }

    private MockHttpServletRequestBuilder create(String requestBody) {
        return post("/api/v1/work-orders").contentType("application/json").content(requestBody);
    }

    private MockHttpServletRequestBuilder transition(String ifMatch, String requestBody) {
        return patch("/api/v1/work-orders/" + NEW_WORK_ORDER + "/status")
                .header("If-Match", ifMatch).contentType("application/json").content(requestBody);
    }

    /** What every invalid-request 400 shares. Returns the problem body for further checks. */
    private JsonNode assertInvalidRequest(MvcResult result) throws Exception {
        assertThat(result.getResponse().getStatus()).isEqualTo(400);
        assertThat(result.getResponse().getContentType()).contains("problem+json");
        JsonNode problem = body(result);
        assertThat(problem.get("type").asText()).isEqualTo(INVALID_REQUEST);
        assertThat(problem.get("title").asText()).isEqualTo("Invalid request");
        assertThat(problem.get("status").asInt()).isEqualTo(400);
        // Never leak parser internals to clients
        assertThat(problem.toString()).doesNotContain("Exception", "com.fasterxml", "tools.jackson", "Cannot deserialize");
        return problem;
    }

    // ---- malformed JSON ------------------------------------------------------------------

    @Test
    void malformedJsonReturnsInvalidRequestProblem() throws Exception {
        JsonNode problem = assertInvalidRequest(call(create("{\"title\": \"Broken")));
        assertThat(problem.get("detail").asText()).isEqualTo("Malformed JSON or invalid request value.");
    }

    @Test
    void emptyBodyReturnsInvalidRequestProblem() throws Exception {
        JsonNode problem = assertInvalidRequest(call(post("/api/v1/work-orders").contentType("application/json")));
        assertThat(problem.get("detail").asText()).isEqualTo("Malformed JSON or invalid request value.");
    }

    // ---- enums ---------------------------------------------------------------------------

    @Test
    void unknownPriorityInBodyReturnsInvalidRequestProblem() throws Exception {
        String bad = "{\"title\":\"T\",\"description\":\"D\",\"priority\":\"URGENT\",\"siteId\":\"" + SITE_ID + "\"}";
        JsonNode problem = assertInvalidRequest(call(create(bad)));
        assertThat(problem.get("detail").asText()).isEqualTo("Malformed JSON or invalid request value.");
    }

    @Test
    void unknownStatusInBodyReturnsInvalidRequestProblem() throws Exception {
        assertInvalidRequest(call(transition("\"0\"", "{\"status\":\"FINISHED\"}")));
    }

    @Test
    void unknownStatusFilterNamesTheParameterAndAllowedValues() throws Exception {
        JsonNode problem = assertInvalidRequest(call(get("/api/v1/work-orders").param("status", "BOGUS")));
        assertThat(problem.get("detail").asText()).isEqualTo("Invalid value 'BOGUS' for parameter 'status'");
        assertThat(problem.at("/errors/status").asText()).contains("IN_PROGRESS", "RESOLVED");
    }

    // ---- UUIDs ---------------------------------------------------------------------------

    @Test
    void invalidUuidInBodyReturnsInvalidRequestProblem() throws Exception {
        String bad = "{\"title\":\"T\",\"description\":\"D\",\"priority\":\"HIGH\",\"siteId\":\"not-a-uuid\"}";
        JsonNode problem = assertInvalidRequest(call(create(bad)));
        assertThat(problem.get("detail").asText()).isEqualTo("Malformed JSON or invalid request value.");
    }

    @Test
    void invalidUuidInPathNamesTheValue() throws Exception {
        JsonNode problem = assertInvalidRequest(call(get("/api/v1/work-orders/not-a-uuid")));
        assertThat(problem.get("detail").asText()).isEqualTo("Invalid UUID: not-a-uuid");
        assertThat(problem.at("/errors/id").asText()).isEqualTo("Must be a valid UUID.");
    }

    @Test
    void invalidUuidInQueryNamesTheParameter() throws Exception {
        JsonNode problem = assertInvalidRequest(call(get("/api/v1/work-orders").param("siteId", "nope")));
        assertThat(problem.get("detail").asText()).isEqualTo("Invalid value 'nope' for parameter 'siteId'");
        assertThat(problem.at("/errors/siteId").asText()).isEqualTo("Must be a valid UUID.");
    }

    // ---- other 400s the contract documents -------------------------------------------------

    @Test
    void malformedIfMatchReturnsInvalidRequestProblem() throws Exception {
        JsonNode problem = assertInvalidRequest(call(transition("abc", "{\"status\":\"CANCELLED\"}")));
        assertThat(problem.get("detail").asText()).contains("If-Match");
    }

    @Test
    void unsupportedSortFieldReturnsInvalidRequestProblem() throws Exception {
        JsonNode problem = assertInvalidRequest(call(get("/api/v1/work-orders").param("sortBy", "password")));
        assertThat(problem.get("detail").asText()).isEqualTo("Unsupported sort field: password");
    }

    @Test
    void beanValidationFailureUsesValidationErrorTypeWithFieldMap() throws Exception {
        String bad = "{\"title\":\"\",\"description\":\"D\",\"priority\":\"HIGH\",\"siteId\":\"" + SITE_ID + "\"}";
        MvcResult result = call(create(bad));
        assertThat(result.getResponse().getStatus()).isEqualTo(400);
        JsonNode problem = body(result);
        assertThat(problem.get("type").asText()).isEqualTo(VALIDATION_ERROR);
        assertThat(problem.at("/errors/title").isMissingNode()).isFalse();
    }

    // ---- contract promises: server-side audit identity and server-side deadline -----------

    @Test
    void clientSuppliedActorAndDeadlineAreIgnored() throws Exception {
        String sneaky = "{\"title\":\"Ignore test\",\"description\":\"Unknown fields must not apply\","
                + "\"priority\":\"HIGH\",\"siteId\":\"" + SITE_ID + "\","
                + "\"targetResolutionAt\":\"2020-01-01T00:00:00Z\",\"changedBy\":\"Mallory\"}";
        MvcResult created = call(create(sneaky));
        assertThat(created.getResponse().getStatus()).isEqualTo(201);
        JsonNode work = body(created);
        assertThat(work.get("targetResolutionAt").asText().startsWith("2020")).isFalse();
        assertThat(work.get("targetResolutionAt").asText()).isEqualTo(work.at("/sla/resolutionDueAt").asText());

        String id = work.get("id").asText();
        MvcResult assigned = call(patch("/api/v1/work-orders/" + id + "/assignment")
                .header("If-Match", "\"0\"").contentType("application/json")
                .content("{\"technicianId\":\"" + TECH_1 + "\",\"changedBy\":\"Mallory\"}"));
        assertThat(assigned.getResponse().getStatus()).isEqualTo(200);

        JsonNode history = body(call(get("/api/v1/work-orders/" + id + "/history")));
        for (JsonNode row : history) {
            assertThat(row.get("changedByDisplayName").asText()).isNotEqualTo("Mallory");
            assertThat(row.get("changedByUserId").asText()).isNotBlank();
        }
    }

    // ---- optional: only keep if you add the MissingServletRequestParameterException handler ----

    @Test
    void missingRequiredQueryParameterReturnsInvalidRequestProblem() throws Exception {
        JsonNode problem = assertInvalidRequest(call(get("/api/v1/reference/assets")));
        assertThat(problem.at("/errors/siteId").isMissingNode()).isFalse();
    }
}