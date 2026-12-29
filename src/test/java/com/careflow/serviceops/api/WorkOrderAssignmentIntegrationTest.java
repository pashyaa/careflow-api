package com.careflow.serviceops.api;

import com.careflow.serviceops.support.AbstractPostgresIntegrationTest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.context.WebApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.setup.MockMvcBuilders.webAppContextSetup;

/** CFP-01: assignment is the only path into ASSIGNED; terminal orders cannot be assigned. */
class WorkOrderAssignmentIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final String SITE_ID = "10000000-0000-0000-0000-000000000001";
    private static final String TECH_1 = "30000000-0000-0000-0000-000000000001";
    private static final String TECH_2 = "30000000-0000-0000-0000-000000000002";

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

    // ---- helpers ----
    private JsonNode body(MvcResult r) throws Exception {
        return json.readTree(r.getResponse().getContentAsString());
    }

    private String createWorkOrder() throws Exception {
        String req = """
                {"title":"CFP-01 test","description":"Assignment path check","priority":"HIGH","siteId":"%s"}"""
                .formatted(SITE_ID);
        MvcResult r = mvc.perform(post("/api/v1/work-orders").header("Authorization", "Bearer " + token)
                .contentType("application/json").content(req)).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(201);
        return body(r).get("id").asText();
    }

    private MvcResult assign(String id, String tech, long version) throws Exception {
        return mvc.perform(patch("/api/v1/work-orders/" + id + "/assignment")
                .header("Authorization", "Bearer " + token)
                .header("If-Match", "\"" + version + "\"")
                .contentType("application/json")
                .content("{\"technicianId\":\"" + tech + "\"}")).andReturn();
    }

    private MvcResult setStatus(String id, long version, String requestBody) throws Exception {
        return mvc.perform(patch("/api/v1/work-orders/" + id + "/status")
                .header("Authorization", "Bearer " + token)
                .header("If-Match", "\"" + version + "\"")
                .contentType("application/json").content(requestBody)).andReturn();
    }

    private long version(String id) {
        return jdbc.queryForObject("SELECT version FROM work_orders WHERE id = ?::uuid", Long.class, id);
    }
    private String status(String id) {
        return jdbc.queryForObject("SELECT status FROM work_orders WHERE id = ?::uuid", String.class, id);
    }
    private String technician(String id) {
        return jdbc.queryForObject("SELECT assigned_technician_id::text FROM work_orders WHERE id = ?::uuid",
                String.class, id);
    }
    private int historyCount(String id) {
        return jdbc.queryForObject("SELECT count(*) FROM work_order_status_history WHERE work_order_id = ?::uuid",
                Integer.class, id);
    }
    private JsonNode history(String id) throws Exception {
        MvcResult r = mvc.perform(get("/api/v1/work-orders/" + id + "/history")
                .header("Authorization", "Bearer " + token)).andReturn();
        assertThat(r.getResponse().getStatus()).isEqualTo(200);
        return body(r);
    }

    // ---- tests ----

    @Test
    void reassignmentAddsOneEventWithActorTechniciansAndTimestamp() throws Exception {
        String id = createWorkOrder();
        assertThat(assign(id, TECH_1, 0).getResponse().getStatus()).isEqualTo(200);
        int before = historyCount(id);

        assertThat(assign(id, TECH_2, 1).getResponse().getStatus()).isEqualTo(200);

        assertThat(historyCount(id)).isEqualTo(before + 1);
        assertThat(version(id)).isEqualTo(2);
        JsonNode entry = history(id).get(before);
        assertThat(entry.get("eventType").asText()).isEqualTo("REASSIGNMENT");
        assertThat(entry.get("fromStatus").asText()).isEqualTo("ASSIGNED");
        assertThat(entry.get("toStatus").asText()).isEqualTo("ASSIGNED");
        assertThat(entry.get("previousTechnicianId").asText()).isEqualTo(TECH_1);
        assertThat(entry.get("nextTechnicianId").asText()).isEqualTo(TECH_2);
        assertThat(entry.get("previousTechnicianName").asText()).isNotBlank();
        assertThat(entry.get("nextTechnicianName").asText()).isNotBlank();
        assertThat(entry.get("changedByDisplayName").asText()).isNotBlank();
        assertThat(entry.get("changedAt").isNull()).isFalse();
    }

    @Test
    void sameAssigneeIsANoOp() throws Exception {
        String id = createWorkOrder();
        assertThat(assign(id, TECH_1, 0).getResponse().getStatus()).isEqualTo(200);
        int before = historyCount(id);

        MvcResult again = assign(id, TECH_1, 1);

        assertThat(again.getResponse().getStatus()).isEqualTo(200);
        assertThat(again.getResponse().getHeader("ETag")).isEqualTo("\"1\"");
        assertThat(version(id)).isEqualTo(1);
        assertThat(historyCount(id)).isEqualTo(before);
    }

    @Test
    void staleReassignmentWritesNothing() throws Exception {
        String id = createWorkOrder();
        assertThat(assign(id, TECH_1, 0).getResponse().getStatus()).isEqualTo(200);
        int before = historyCount(id);

        assertThat(assign(id, TECH_2, 0).getResponse().getStatus()).isEqualTo(409);

        assertThat(technician(id)).isEqualTo(TECH_1);
        assertThat(version(id)).isEqualTo(1);
        assertThat(historyCount(id)).isEqualTo(before);
    }

    @Test
    void failedHistoryWriteRollsBackTheReassignment() throws Exception {
        String id = createWorkOrder();
        assertThat(assign(id, TECH_1, 0).getResponse().getStatus()).isEqualTo(200);
        int before = historyCount(id);

        jdbc.execute("""
                CREATE OR REPLACE FUNCTION fail_reassignment_history() RETURNS trigger AS $$
                BEGIN
                    IF NEW.event_type = 'REASSIGNMENT' THEN
                        RAISE EXCEPTION 'forced history failure';
                    END IF;
                    RETURN NEW;
                END; $$ LANGUAGE plpgsql""");
        jdbc.execute("""
                CREATE TRIGGER trg_fail_reassignment_history BEFORE INSERT ON work_order_status_history
                FOR EACH ROW EXECUTE FUNCTION fail_reassignment_history()""");
        try {
            assertThatThrownBy(() -> assign(id, TECH_2, 1));
        } finally {
            jdbc.execute("DROP TRIGGER IF EXISTS trg_fail_reassignment_history ON work_order_status_history");
            jdbc.execute("DROP FUNCTION IF EXISTS fail_reassignment_history()");
        }

        assertThat(technician(id)).isEqualTo(TECH_1);
        assertThat(version(id)).isEqualTo(1);
        assertThat(historyCount(id)).isEqualTo(before);
    }

    @Test
    void rowWrittenWithoutTheNewColumnsStaysReadable() throws Exception {
        String id = createWorkOrder();
        jdbc.update("""
                INSERT INTO work_order_status_history
                    (id, organization_id, work_order_id, from_status, to_status, note,
                     changed_by_display_name, changed_at)
                SELECT gen_random_uuid(), organization_id, id, 'NEW', 'ASSIGNED', 'Legacy entry',
                       'Legacy user', now()
                FROM work_orders WHERE id = ?::uuid""", id);

        JsonNode entry = history(id).get(1);

        assertThat(entry.get("note").asText()).isEqualTo("Legacy entry");
        assertThat(entry.get("eventType").asText()).isEqualTo("STATUS_CHANGE");
        assertThat(entry.get("previousTechnicianId").isNull()).isTrue();
        assertThat(entry.get("nextTechnicianId").isNull()).isTrue();
    }

    @Test
    void directAssignedStatusRequestIsRejectedAndLeavesOrderUntouched() throws Exception {
        String id = createWorkOrder();
        long versionBefore = version(id);
        int historyBefore = historyCount(id);

        MvcResult result = setStatus(id, versionBefore, "{\"status\":\"ASSIGNED\"}");

        assertThat(result.getResponse().getStatus()).isEqualTo(409);
        assertThat(status(id)).isEqualTo("NEW");
        assertThat(technician(id)).isNull();
        assertThat(version(id)).isEqualTo(versionBefore);
        assertThat(historyCount(id)).isEqualTo(historyBefore);
    }

    @Test
    void assigningResolvedOrderIsRejectedWithVersionAndHistoryUnchanged() throws Exception {
        String id = createWorkOrder();
        assertThat(assign(id, TECH_1, 0).getResponse().getStatus()).isEqualTo(200);
        assertThat(setStatus(id, version(id), "{\"status\":\"IN_PROGRESS\"}").getResponse().getStatus()).isEqualTo(200);
        MvcResult resolved = setStatus(id, version(id), """
                {"status":"RESOLVED","reasonCode":"FIXED","note":"Replaced the faulty sensor."}""");
        assertThat(resolved.getResponse().getStatus()).isEqualTo(200);

        assertTerminalAssignmentRejected(id);
    }

    @Test
    void assigningCancelledOrderIsRejectedWithVersionAndHistoryUnchanged() throws Exception {
        String id = createWorkOrder();
        MvcResult cancelled = setStatus(id, version(id), """
                {"status":"CANCELLED","reasonCode":"DUPLICATE","note":"Duplicate of another order."}""");
        assertThat(cancelled.getResponse().getStatus()).isEqualTo(200);

        assertTerminalAssignmentRejected(id);
    }

    private void assertTerminalAssignmentRejected(String id) throws Exception {
        long versionBefore = version(id);
        int historyBefore = historyCount(id);
        String statusBefore = status(id);
        String technicianBefore = technician(id);

        MvcResult result = assign(id, TECH_2, versionBefore);

        assertThat(result.getResponse().getStatus()).isEqualTo(409);
        assertThat(status(id)).isEqualTo(statusBefore);
        assertThat(technician(id)).isEqualTo(technicianBefore);
        assertThat(version(id)).isEqualTo(versionBefore);
        assertThat(historyCount(id)).isEqualTo(historyBefore);
    }

    @Test
    void firstAssignmentSetsTechnicianStatusAndOneHistoryEventTogether() throws Exception {
        String id = createWorkOrder();
        int historyBefore = historyCount(id);

        assertThat(assign(id, TECH_1, 0).getResponse().getStatus()).isEqualTo(200);

        assertThat(status(id)).isEqualTo("ASSIGNED");
        assertThat(technician(id)).isEqualTo(TECH_1);
        assertThat(version(id)).isEqualTo(1);
        assertThat(historyCount(id)).isEqualTo(historyBefore + 1);
        assertThat(jdbc.queryForObject("""
                SELECT count(*) FROM work_order_status_history
                WHERE work_order_id = ?::uuid AND from_status = 'NEW' AND to_status = 'ASSIGNED'""",
                Integer.class, id)).isEqualTo(1);
    }

    @Test
    void failedHistoryWriteRollsBackTheWholeFirstAssignment() throws Exception {
        String id = createWorkOrder();
        long versionBefore = version(id);
        int historyBefore = historyCount(id);

        // Force the history INSERT to fail at database level.
        jdbc.execute("""
                CREATE OR REPLACE FUNCTION fail_assigned_history() RETURNS trigger AS $$
                BEGIN
                    IF NEW.to_status = 'ASSIGNED' THEN
                        RAISE EXCEPTION 'forced history failure';
                    END IF;
                    RETURN NEW;
                END; $$ LANGUAGE plpgsql""");
        jdbc.execute("""
                CREATE TRIGGER trg_fail_assigned_history BEFORE INSERT ON work_order_status_history
                FOR EACH ROW EXECUTE FUNCTION fail_assigned_history()""");
        try {
            // No generic exception handler exists, so MockMvc surfaces the failure as an exception.
            assertThatThrownBy(() -> assign(id, TECH_1, versionBefore));
        } finally {
            jdbc.execute("DROP TRIGGER IF EXISTS trg_fail_assigned_history ON work_order_status_history");
            jdbc.execute("DROP FUNCTION IF EXISTS fail_assigned_history()");
        }

        assertThat(status(id)).isEqualTo("NEW");
        assertThat(technician(id)).isNull();
        assertThat(version(id)).isEqualTo(versionBefore);
        assertThat(historyCount(id)).isEqualTo(historyBefore);
    }

    @Test
    void activeReassignmentStillWorksAndStaleVersionStillConflicts() throws Exception {
        String id = createWorkOrder();
        assertThat(assign(id, TECH_1, 0).getResponse().getStatus()).isEqualTo(200);

        MvcResult stale = assign(id, TECH_2, 0);
        assertThat(stale.getResponse().getStatus()).isEqualTo(409);
        assertThat(body(stale).get("code").asText()).isEqualTo("VERSION_CONFLICT");

        assertThat(assign(id, TECH_2, 1).getResponse().getStatus()).isEqualTo(200);
        assertThat(technician(id)).isEqualTo(TECH_2);
        assertThat(status(id)).isEqualTo("ASSIGNED");
    }
}