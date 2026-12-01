package com.careflow.serviceops.api;

import com.careflow.serviceops.support.TenantMatrixSupport;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * CURRENT BEHAVIOUR, recorded for scope review (see Docs/TENANT_ACCESS_MATRIX.md).
 *
 * The tenant is the ONLY row-level boundary today. Inside one tenant, roles differ in which ENDPOINTS
 * they may call, not in which ROWS they may see. These tests pin that down so that a later, tighter
 * access model (own work orders only for technicians, site/customer scoping for viewers) is a visible,
 * deliberate change: when such a model is approved, these tests are expected to be rewritten.
 *
 * Do NOT "fix" a failure here by loosening the assertion. A failure means row-level visibility changed
 * and the scope decision needs to be re-confirmed.
 */
@DisplayName("CURRENT BEHAVIOUR - tenant-wide visibility within one organization")
class TenantWideVisibilityIntegrationTest extends TenantMatrixSupport {

    private static final String JAMIE_USER_ID = "60000000-0000-0000-0000-000000000002";
    private static final String WORK_ORDER_OF_ANOTHER_TECHNICIAN = "40000000-0000-0000-0000-000000000002"; // Rohan Mehta

    @Test
    @DisplayName("a customer viewer sees every site and customer in the tenant, not just one customer's")
    void viewerSeesAllCustomersOfTheTenant() throws Exception {
        MvcResult result = send(Persona.M_VIEWER, get("/api/v1/work-orders").param("size", "100"));

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        JsonNode page = json(result);
        assertThat(page.get("totalElements").asLong())
                .isEqualTo(count("select count(*) from work_orders where organization_id = ?::uuid", ORG_MERIDIAN));

        Set<String> customersSeen = new HashSet<>();
        page.get("content").forEach(wo -> customersSeen.add(wo.at("/site/customerName").asText()));
        List<String> customersInTenant = jdbc.queryForList(
                "select distinct customer_name from service_sites where organization_id = ?::uuid",
                String.class, ORG_MERIDIAN);
        assertThat(customersSeen).containsExactlyInAnyOrderElementsOf(customersInTenant);
        assertThat(customersSeen.size()).isGreaterThan(1);
    }

    @Test
    @DisplayName("a customer viewer can read history including who acted, and the assigned technician's email")
    void viewerSeesActorIdentitiesAndTechnicianContactDetails() throws Exception {
        JsonNode history = json(send(Persona.M_VIEWER,
                get("/api/v1/work-orders/" + MERIDIAN.woRead() + "/history")));
        assertThat(history.size()).isEqualTo(3);
        Set<String> actors = new HashSet<>();
        history.forEach(entry -> actors.add(entry.get("changedByDisplayName").asText()));
        assertThat(actors).contains("Ananya Rao");

        JsonNode detail = json(send(Persona.M_VIEWER, get("/api/v1/work-orders/" + MERIDIAN.woRead())));
        assertThat(detail.at("/assignedTechnician/email").asText()).isNotBlank();
    }

    @Test
    @DisplayName("a technician sees all tenant work orders, including ones assigned to other technicians")
    void technicianSeesWorkAssignedToOthers() throws Exception {
        JsonNode page = json(send(Persona.M_TECH, get("/api/v1/work-orders").param("size", "100")));
        assertThat(page.get("totalElements").asLong())
                .isEqualTo(count("select count(*) from work_orders where organization_id = ?::uuid", ORG_MERIDIAN));

        MvcResult others = send(Persona.M_TECH, get("/api/v1/work-orders/" + WORK_ORDER_OF_ANOTHER_TECHNICIAN));
        assertThat(others.getResponse().getStatus()).isEqualTo(200);
        assertThat(json(others).at("/assignedTechnician/name").asText()).isEqualTo("Rohan Mehta");
    }

    @Test
    @DisplayName("a technician can change the status of a work order assigned to someone else")
    void technicianCanTransitionAnotherTechniciansWorkOrder() throws Exception {
        MvcResult result = send(Persona.M_TECH, jsonPatch(
                "/api/v1/work-orders/" + WORK_ORDER_OF_ANOTHER_TECHNICIAN + "/status",
                versionOf(WORK_ORDER_OF_ANOTHER_TECHNICIAN), "{\"status\":\"IN_PROGRESS\"}"));

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(count("select count(*) from work_order_status_history "
                        + "where work_order_id = ?::uuid and changed_by_user_id = ?::uuid",
                WORK_ORDER_OF_ANOTHER_TECHNICIAN, JAMIE_USER_ID)).isEqualTo(1);
    }

    @Test
    @DisplayName("an administrator is tenant-wide, not global: Meridian admin cannot see Solstice data")
    void administratorIsBoundedByTheTenant() throws Exception {
        JsonNode page = json(send(Persona.M_ADMIN, get("/api/v1/work-orders").param("size", "100")));

        assertThat(idsOf(page.get("content"))).doesNotContain(SOLSTICE.woRead());
        assertThat(send(Persona.M_ADMIN, get("/api/v1/work-orders/" + SOLSTICE.woRead()))
                .getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    @DisplayName("user accounts are not linked to technician records, so 'my work orders' cannot be derived today")
    void thereIsNoLinkBetweenAUserAndATechnician() {
        long linkColumns = count("select count(*) from information_schema.columns "
                + "where table_schema = 'public' and ((table_name = 'users' and column_name like '%technician%') "
                + "or (table_name = 'technicians' and column_name like '%user%'))");

        assertThat(linkColumns).isZero();
    }

    @Test
    @DisplayName("reason codes are global reference data, identical for every tenant")
    void reasonCodesAreSharedAcrossTenants() throws Exception {
        for (String status : List.of("RESOLVED", "CANCELLED")) {
            JsonNode meridian = json(send(Persona.M_PLANNER,
                    get("/api/v1/reference/reason-codes").param("status", status)));
            JsonNode solstice = json(send(Persona.S_PLANNER,
                    get("/api/v1/reference/reason-codes").param("status", status)));

            assertThat(meridian.size()).isPositive();
            assertThat(solstice).isEqualTo(meridian);
        }
    }
}