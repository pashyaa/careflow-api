package com.careflow.serviceops.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.context.WebApplicationContext;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

/**
 * Shared fixtures for the tenant / role boundary tests.
 *
 * Two organizations, four roles each:
 *   Meridian  (V1-V6 seed)  admin.riley, planner.pat, tech.jamie, viewer.morgan
 *   Solstice  (V7 seed)     admin.kai,   planner.dana, + tech.sam and viewer.lee added here
 *
 * V7 only seeds a planner and an admin for Solstice, so the technician and viewer accounts are
 * inserted per test, AFTER the base class has reset the database to the migration baseline.
 */
public abstract class TenantMatrixSupport extends AbstractPostgresIntegrationTest {

    // ---- roles (value after "ROLE_") -----------------------------------------------------
    public static final String ADMIN = "ADMIN";
    public static final String PLANNER = "PLANNER";
    public static final String TECHNICIAN = "TECHNICIAN";
    public static final String VIEWER = "CUSTOMER_VIEWER";

    // ---- organizations -------------------------------------------------------------------
    public static final String ORG_MERIDIAN = "70000000-0000-0000-0000-000000000001";
    public static final String ORG_SOLSTICE = "70000000-0000-0000-0000-000000000002";

    /** An id that exists in neither tenant. Used to compare "foreign" vs "missing" responses. */
    public static final String MISSING_ID = "ffffffff-0000-0000-0000-000000000000";

    /** Seeded ids that the tests drive. Meridian has several work orders, Solstice has one. */
    public record Tenant(String label, String orgId, String site, String asset, String tech,
                         String woRead, String woAssign, long woAssignVersion,
                         String woStatus, long woStatusVersion, String policy) {
    }

    public static final Tenant MERIDIAN = new Tenant("Meridian", ORG_MERIDIAN,
            "10000000-0000-0000-0000-000000000001",   // BLR-DC-01
            "20000000-0000-0000-0000-000000000001",   // HVAC-BLR-014
            "30000000-0000-0000-0000-000000000001",   // Ananya Rao
            "40000000-0000-0000-0000-000000000001",   // IN_PROGRESS, 3 history rows
            "40000000-0000-0000-0000-000000000003", 0, // NEW, version 0
            "40000000-0000-0000-0000-000000000002", 1, // ASSIGNED to Rohan Mehta, version 1
            "80000000-0000-0000-0000-000000000001");  // Critical - default

    public static final Tenant SOLSTICE = new Tenant("Solstice", ORG_SOLSTICE,
            "10000000-0000-0000-0000-000000000101",   // BLR-DC-01 (same code as Meridian)
            "20000000-0000-0000-0000-000000000101",   // HVAC-BLR-014 (same tag as Meridian)
            "30000000-0000-0000-0000-000000000101",   // Farhan Sheikh
            "40000000-0000-0000-0000-000000000101",   // ASSIGNED, 2 history rows
            "40000000-0000-0000-0000-000000000101", 1,
            "40000000-0000-0000-0000-000000000101", 1,
            "80000000-0000-0000-0000-000000000101");

    /** Every account the matrix logs in as. */
    public enum Persona {
        M_ADMIN("admin.riley@careflow.local", "Administrator#2026", MERIDIAN, ADMIN),
        M_PLANNER("planner.pat@careflow.local", "Planner#2026", MERIDIAN, PLANNER),
        M_TECH("tech.jamie@careflow.local", "Technician#2026", MERIDIAN, TECHNICIAN),
        M_VIEWER("viewer.morgan@careflow.local", "Viewer#2026", MERIDIAN, VIEWER),
        S_ADMIN("admin.kai@solstice.local", "Administrator#2026", SOLSTICE, ADMIN),
        S_PLANNER("planner.dana@solstice.local", "Planner#2026", SOLSTICE, PLANNER),
        S_TECH("tech.sam@solstice.local", "Technician#2026", SOLSTICE, TECHNICIAN),
        S_VIEWER("viewer.lee@solstice.local", "Viewer#2026", SOLSTICE, VIEWER);

        private final String email;
        private final String password;
        private final Tenant tenant;
        private final String role;

        Persona(String email, String password, Tenant tenant, String role) {
            this.email = email;
            this.password = password;
            this.tenant = tenant;
            this.role = role;
        }

        public String email() { return email; }
        public String password() { return password; }
        public Tenant tenant() { return tenant; }
        public String role() { return role; }

        /** The other organization: the one this persona must never be able to see or touch. */
        public Tenant other() { return tenant == MERIDIAN ? SOLSTICE : MERIDIAN; }
    }

    // ---- plumbing ------------------------------------------------------------------------

    private static final Map<String, String> TOKENS = new ConcurrentHashMap<>();
    private static final Map<String, String> HASHES = new ConcurrentHashMap<>();

    @Autowired protected WebApplicationContext context;
    @Autowired private PasswordEncoder passwordEncoder;

    protected final ObjectMapper json = new ObjectMapper().findAndRegisterModules();
    protected MockMvc mvc;

    @BeforeEach
    void buildMockMvcAndSeedSolsticeCrew() {
        mvc = webAppContextSetup(context).apply(springSecurity()).build();
        insertSolsticeUser("60000000-0000-0000-0000-000000000007", "tech.sam@solstice.local",
                "Technician#2026", "Sam Okoye", "ROLE_TECHNICIAN");
        insertSolsticeUser("60000000-0000-0000-0000-000000000008", "viewer.lee@solstice.local",
                "Viewer#2026", "Lee Chen", "ROLE_CUSTOMER_VIEWER");
    }

    private void insertSolsticeUser(String id, String email, String password, String displayName, String roleName) {
        // bcrypt cost 12 is slow, so hash each password once per JVM.
        String hash = HASHES.computeIfAbsent(password, passwordEncoder::encode);
        jdbc.update("insert into users (id, email, password, enabled, display_name, organization_id) "
                + "values (?::uuid, ?, ?, true, ?, ?::uuid)", id, email, hash, displayName, ORG_SOLSTICE);
        jdbc.update("insert into user_roles (user_id, role_id) select ?::uuid, id from roles where name = ?",
                id, roleName);
    }

    /** Logs in once per account per JVM. A null persona means "send no credentials". */
    protected MvcResult send(Persona as, MockHttpServletRequestBuilder request) throws Exception {
        if (as != null) {
            request.header("Authorization", "Bearer " + tokenFor(as));
        }
        return mvc.perform(request).andReturn();
    }

    protected String tokenFor(Persona persona) throws Exception {
        String cached = TOKENS.get(persona.email());
        if (cached != null) {
            return cached;
        }
        MvcResult login = mvc.perform(post("/api/v1/auth/login")
                        .contentType("application/json")
                        .content("{\"email\":\"" + persona.email() + "\",\"password\":\"" + persona.password() + "\"}"))
                .andReturn();
        assertThat(login.getResponse().getStatus()).as("login as " + persona).isEqualTo(200);
        String token = json(login).get("token").asText();
        TOKENS.put(persona.email(), token);
        return token;
    }

    // ---- request builders ----------------------------------------------------------------

    protected static MockHttpServletRequestBuilder jsonPost(String url, String body) {
        return post(url).contentType("application/json").content(body);
    }

    protected static MockHttpServletRequestBuilder jsonPatch(String url, long version, String body) {
        return patch(url).header("If-Match", "\"" + version + "\"").contentType("application/json").content(body);
    }

    protected static MockHttpServletRequestBuilder jsonPut(String url, String body) {
        return put(url).contentType("application/json").content(body);
    }

    protected static String createWorkOrderBody(String siteId, String assetId, String priority) {
        String asset = assetId == null ? "" : ",\"assetId\":\"" + assetId + "\"";
        return "{\"title\":\"Boundary probe\",\"description\":\"Tenant boundary test\",\"priority\":\""
                + priority + "\",\"siteId\":\"" + siteId + "\"" + asset + "}";
    }

    protected static String policyBody(String name) {
        return "{\"name\":\"" + name + "\",\"priority\":\"CRITICAL\",\"responseMinutes\":30,"
                + "\"resolutionMinutes\":240,\"businessHoursOnly\":false,\"active\":true}";
    }

    // ---- assertions / reading ------------------------------------------------------------

    protected JsonNode json(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString());
    }

    protected Set<String> idsOf(JsonNode array) {
        Set<String> ids = new LinkedHashSet<>();
        array.forEach(node -> ids.add(node.get("id").asText()));
        return ids;
    }

    /**
     * Status + title + type + detail + instance of an error response, with the requested id replaced
     * by a placeholder. If a foreign id and a missing id produce the same shape, the API leaks
     * nothing about whether the foreign record exists.
     */
    protected String errorShape(MvcResult result, String requestedId) throws Exception {
        JsonNode body = json(result);
        return result.getResponse().getStatus()
                + "|" + body.path("title").asText()
                + "|" + body.path("type").asText()
                + "|" + body.path("detail").asText().replace(requestedId, "{id}")
                + "|" + body.path("instance").asText().replace(requestedId, "{id}");
    }

    protected long count(String sql, Object... args) {
        Long value = jdbc.queryForObject(sql, Long.class, args);
        return value == null ? 0 : value;
    }

    protected long versionOf(String workOrderId) {
        return count("select version from work_orders where id = ?::uuid", workOrderId);
    }
}