package com.careflow.serviceops.api;

import com.careflow.serviceops.support.TenantMatrixSupport;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.test.web.servlet.MvcResult;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * Two organizations on a real PostgreSQL. Proves that, for every role, reads and aggregates only
 * ever reflect the caller's own tenant, same-tenant calls succeed, and a record from the OTHER
 * tenant is answered exactly like a record that does not exist (404, same shape, same wording).
 *
 * Seed data (V7) deliberately reuses the same site code, asset tag, technician code and work order
 * title in both tenants, so any missing organization filter shows up as a duplicate or a leak.
 */
class TenantIsolationIntegrationTest extends TenantMatrixSupport {

    private static final String OPEN = "('NEW','ASSIGNED','IN_PROGRESS','ON_HOLD')";

    // ---- argument sources ----------------------------------------------------------------

    static Stream<Persona> everyone() {
        return Stream.of(Persona.values());
    }

    static Stream<Persona> staff() {
        return everyone().filter(p -> !p.role().equals(VIEWER));
    }

    static Stream<Persona> planners() {
        return everyone().filter(p -> p.role().equals(PLANNER) || p.role().equals(ADMIN));
    }

    static Stream<Persona> admins() {
        return everyone().filter(p -> p.role().equals(ADMIN));
    }

    static Stream<Arguments> everyoneAgainstTheOtherTenantsWorkOrder() {
        return everyone().map(p -> Arguments.of(p, p.other().woRead()));
    }

    static Stream<Arguments> plannersAgainstTheOtherTenantsWorkOrder() {
        return planners().map(p -> Arguments.of(p, p.other().woRead()));
    }

    static Stream<Arguments> staffAgainstTheOtherTenantsWorkOrder() {
        return staff().map(p -> Arguments.of(p, p.other().woRead()));
    }

    // ---- reads: list, detail, history ----------------------------------------------------

    @ParameterizedTest(name = "{0}")
    @MethodSource("everyone")
    void listContainsExactlyTheCallersOwnWorkOrders(Persona persona) throws Exception {
        MvcResult result = send(persona, get("/api/v1/work-orders").param("size", "100"));

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        JsonNode page = json(result);
        Set<String> expected = Set.copyOf(jdbc.queryForList(
                "select id::text from work_orders where organization_id = ?::uuid", String.class,
                persona.tenant().orgId()));
        assertThat(idsOf(page.get("content"))).containsExactlyInAnyOrderElementsOf(expected);
        assertThat(page.get("totalElements").asLong()).isEqualTo(expected.size());
    }

    @Test
    void sameTitleInBothTenantsStaysSeparateWhenSearching() throws Exception {
        JsonNode meridian = json(send(Persona.M_PLANNER,
                get("/api/v1/work-orders").param("query", "cold room temperature")));
        JsonNode solstice = json(send(Persona.S_PLANNER,
                get("/api/v1/work-orders").param("query", "cold room temperature")));

        assertThat(meridian.get("totalElements").asLong()).isEqualTo(1);
        assertThat(meridian.at("/content/0/id").asText()).isEqualTo(MERIDIAN.woRead());
        assertThat(solstice.get("totalElements").asLong()).isEqualTo(1);
        assertThat(solstice.at("/content/0/id").asText()).isEqualTo(SOLSTICE.woRead());
        assertThat(solstice.at("/content/0/site/id").asText()).isEqualTo(SOLSTICE.site());
    }

    @Test
    void listFiltersUsingAForeignSiteOrTechnicianMatchNothing() throws Exception {
        // Current behaviour: a foreign id in a FILTER yields an empty page (200), not a 404.
        for (Persona persona : List.of(Persona.M_PLANNER, Persona.S_PLANNER)) {
            JsonNode bySite = json(send(persona,
                    get("/api/v1/work-orders").param("siteId", persona.other().site())));
            JsonNode byTechnician = json(send(persona,
                    get("/api/v1/work-orders").param("technicianId", persona.other().tech())));

            assertThat(bySite.get("totalElements").asLong()).as("%s siteId filter", persona).isZero();
            assertThat(byTechnician.get("totalElements").asLong()).as("%s technicianId filter", persona).isZero();
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("everyone")
    void sameTenantDetailSucceedsWithTheCurrentVersionAsEtag(Persona persona) throws Exception {
        String id = persona.tenant().woRead();
        MvcResult result = send(persona, get("/api/v1/work-orders/" + id));

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(json(result).get("id").asText()).isEqualTo(id);
        assertThat(result.getResponse().getHeader("ETag")).isEqualTo("\"" + versionOf(id) + "\"");
    }

    @ParameterizedTest(name = "{0} -> {1}")
    @MethodSource("everyoneAgainstTheOtherTenantsWorkOrder")
    void foreignWorkOrderDetailLooksExactlyLikeAMissingOne(Persona persona, String foreignId) throws Exception {
        MvcResult foreign = send(persona, get("/api/v1/work-orders/" + foreignId));
        MvcResult missing = send(persona, get("/api/v1/work-orders/" + MISSING_ID));

        assertThat(foreign.getResponse().getStatus()).isEqualTo(404);
        assertThat(errorShape(foreign, foreignId)).isEqualTo(errorShape(missing, MISSING_ID));
        assertThat(foreign.getResponse().getContentAsString()).doesNotContain(referenceNumberOf(foreignId));
    }

    @ParameterizedTest(name = "{0} -> {1}")
    @MethodSource("everyoneAgainstTheOtherTenantsWorkOrder")
    void foreignWorkOrderHistoryLooksExactlyLikeAMissingOne(Persona persona, String foreignId) throws Exception {
        MvcResult foreign = send(persona, get("/api/v1/work-orders/" + foreignId + "/history"));
        MvcResult missing = send(persona, get("/api/v1/work-orders/" + MISSING_ID + "/history"));

        assertThat(foreign.getResponse().getStatus()).isEqualTo(404);
        assertThat(errorShape(foreign, foreignId)).isEqualTo(errorShape(missing, MISSING_ID));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("everyone")
    void sameTenantHistoryContainsOnlyThatTenantsEntries(Persona persona) throws Exception {
        String id = persona.tenant().woRead();
        MvcResult result = send(persona, get("/api/v1/work-orders/" + id + "/history"));

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        JsonNode history = json(result);
        Set<String> expected = Set.copyOf(jdbc.queryForList(
                "select id::text from work_order_status_history where work_order_id = ?::uuid "
                        + "and organization_id = ?::uuid", String.class, id, persona.tenant().orgId()));
        assertThat(expected).isNotEmpty();
        assertThat(idsOf(history)).containsExactlyInAnyOrderElementsOf(expected);

        // Solstice's history was written by Dana Whitfield; Meridian's must never show that name.
        boolean danaPresent = false;
        for (JsonNode entry : history) {
            danaPresent |= "Dana Whitfield".equals(entry.get("changedByDisplayName").asText());
        }
        assertThat(danaPresent).isEqualTo(persona.tenant() == SOLSTICE);
    }

    // ---- writes against foreign records --------------------------------------------------

    @ParameterizedTest(name = "{0} -> {1}")
    @MethodSource("plannersAgainstTheOtherTenantsWorkOrder")
    void foreignWorkOrderCannotBeAssigned(Persona persona, String foreignId) throws Exception {
        Map<String, Object> before = workOrderRow(foreignId);

        MvcResult foreign = send(persona, jsonPatch("/api/v1/work-orders/" + foreignId + "/assignment",
                versionOf(foreignId), "{\"technicianId\":\"" + persona.tenant().tech() + "\"}"));
        MvcResult missing = send(persona, jsonPatch("/api/v1/work-orders/" + MISSING_ID + "/assignment",
                0, "{\"technicianId\":\"" + persona.tenant().tech() + "\"}"));

        assertThat(foreign.getResponse().getStatus()).isEqualTo(404);
        assertThat(errorShape(foreign, foreignId)).isEqualTo(errorShape(missing, MISSING_ID));
        assertThat(workOrderRow(foreignId)).isEqualTo(before);
    }

    @ParameterizedTest(name = "{0} -> {1}")
    @MethodSource("staffAgainstTheOtherTenantsWorkOrder")
    void foreignWorkOrderStatusCannotBeChanged(Persona persona, String foreignId) throws Exception {
        Map<String, Object> before = workOrderRow(foreignId);
        long historyBefore = count("select count(*) from work_order_status_history where work_order_id = ?::uuid",
                foreignId);

        MvcResult foreign = send(persona, jsonPatch("/api/v1/work-orders/" + foreignId + "/status",
                versionOf(foreignId), "{\"status\":\"IN_PROGRESS\"}"));
        MvcResult missing = send(persona, jsonPatch("/api/v1/work-orders/" + MISSING_ID + "/status",
                0, "{\"status\":\"IN_PROGRESS\"}"));

        assertThat(foreign.getResponse().getStatus()).isEqualTo(404);
        assertThat(errorShape(foreign, foreignId)).isEqualTo(errorShape(missing, MISSING_ID));
        assertThat(workOrderRow(foreignId)).isEqualTo(before);
        assertThat(count("select count(*) from work_order_status_history where work_order_id = ?::uuid", foreignId))
                .isEqualTo(historyBefore);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("planners")
    void assigningAForeignTechnicianToAnOwnWorkOrderIsNotFound(Persona persona) throws Exception {
        String ownWorkOrder = persona.tenant().woAssign();
        Map<String, Object> before = workOrderRow(ownWorkOrder);

        MvcResult foreign = send(persona, jsonPatch("/api/v1/work-orders/" + ownWorkOrder + "/assignment",
                versionOf(ownWorkOrder), "{\"technicianId\":\"" + persona.other().tech() + "\"}"));
        MvcResult missing = send(persona, jsonPatch("/api/v1/work-orders/" + ownWorkOrder + "/assignment",
                versionOf(ownWorkOrder), "{\"technicianId\":\"" + MISSING_ID + "\"}"));

        assertThat(foreign.getResponse().getStatus()).isEqualTo(404);
        assertThat(errorShape(foreign, persona.other().tech())).isEqualTo(errorShape(missing, MISSING_ID));
        assertThat(workOrderRow(ownWorkOrder)).isEqualTo(before);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("planners")
    void creatingAgainstAForeignSiteOrAssetIsNotFoundAndCreatesNothing(Persona persona) throws Exception {
        long before = count("select count(*) from work_orders");

        MvcResult foreignSite = send(persona, jsonPost("/api/v1/work-orders",
                createWorkOrderBody(persona.other().site(), null, "HIGH")));
        MvcResult missingSite = send(persona, jsonPost("/api/v1/work-orders",
                createWorkOrderBody(MISSING_ID, null, "HIGH")));
        MvcResult foreignAsset = send(persona, jsonPost("/api/v1/work-orders",
                createWorkOrderBody(persona.tenant().site(), persona.other().asset(), "HIGH")));
        MvcResult missingAsset = send(persona, jsonPost("/api/v1/work-orders",
                createWorkOrderBody(persona.tenant().site(), MISSING_ID, "HIGH")));

        assertThat(foreignSite.getResponse().getStatus()).isEqualTo(404);
        assertThat(errorShape(foreignSite, persona.other().site())).isEqualTo(errorShape(missingSite, MISSING_ID));
        assertThat(foreignAsset.getResponse().getStatus()).isEqualTo(404);
        assertThat(errorShape(foreignAsset, persona.other().asset())).isEqualTo(errorShape(missingAsset, MISSING_ID));
        assertThat(count("select count(*) from work_orders")).isEqualTo(before);
    }

    @Test
    void theClientCannotChooseTheTenantOfANewWorkOrder() throws Exception {
        String spoofedBody = "{\"title\":\"Spoof attempt\",\"description\":\"Tries to land in Meridian\","
                + "\"priority\":\"HIGH\",\"siteId\":\"" + SOLSTICE.site() + "\","
                + "\"organizationId\":\"" + ORG_MERIDIAN + "\"}";

        MvcResult created = send(Persona.S_PLANNER,
                jsonPost("/api/v1/work-orders", spoofedBody).header("X-Organization-Id", ORG_MERIDIAN));

        assertThat(created.getResponse().getStatus()).isEqualTo(201);
        String id = json(created).get("id").asText();
        assertThat(jdbc.queryForObject("select organization_id::text from work_orders where id = ?::uuid",
                String.class, id)).isEqualTo(ORG_SOLSTICE);
    }

    // ---- reference data ------------------------------------------------------------------

    @ParameterizedTest(name = "{0}")
    @MethodSource("staff")
    void referenceListsContainOnlyTheCallersTenant(Persona persona) throws Exception {
        String org = persona.tenant().orgId();

        JsonNode sites = json(send(persona, get("/api/v1/reference/sites")));
        assertThat(idsOf(sites)).containsExactlyInAnyOrderElementsOf(jdbc.queryForList(
                "select id::text from service_sites where organization_id = ?::uuid and active",
                String.class, org));

        JsonNode technicians = json(send(persona, get("/api/v1/reference/technicians")));
        assertThat(idsOf(technicians)).containsExactlyInAnyOrderElementsOf(jdbc.queryForList(
                "select id::text from technicians where organization_id = ?::uuid and active",
                String.class, org));

        JsonNode assets = json(send(persona, get("/api/v1/reference/assets").param("siteId", persona.tenant().site())));
        assertThat(idsOf(assets)).containsExactlyInAnyOrderElementsOf(jdbc.queryForList(
                "select id::text from assets where site_id = ?::uuid and organization_id = ?::uuid "
                        + "and status <> 'RETIRED'", String.class, persona.tenant().site(), org));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("staff")
    void assetsOfAForeignSiteAreNotFoundRatherThanAnEmptyList(Persona persona) throws Exception {
        MvcResult foreign = send(persona, get("/api/v1/reference/assets").param("siteId", persona.other().site()));
        MvcResult missing = send(persona, get("/api/v1/reference/assets").param("siteId", MISSING_ID));

        assertThat(foreign.getResponse().getStatus()).isEqualTo(404);
        assertThat(errorShape(foreign, persona.other().site())).isEqualTo(errorShape(missing, MISSING_ID));
    }

    // ---- dashboard aggregates ------------------------------------------------------------

    @ParameterizedTest(name = "{0}")
    @MethodSource("planners")
    void dashboardAggregatesEqualTheCallersOwnRows(Persona persona) throws Exception {
        String org = persona.tenant().orgId();
        JsonNode summary = json(send(persona, get("/api/v1/dashboard/summary")));

        assertThat(summary.get("openWorkOrders").asLong()).isEqualTo(count(
                "select count(*) from work_orders where organization_id = ?::uuid and status in " + OPEN, org));
        assertThat(summary.get("unassignedWorkOrders").asLong()).isEqualTo(count(
                "select count(*) from work_orders where organization_id = ?::uuid and status in " + OPEN
                        + " and assigned_technician_id is null", org));
        assertThat(summary.get("criticalOpenWorkOrders").asLong()).isEqualTo(count(
                "select count(*) from work_orders where organization_id = ?::uuid and status in " + OPEN
                        + " and priority = 'CRITICAL'", org));
        assertThat(summary.get("overdueWorkOrders").asLong()).isEqualTo(count(
                "select count(*) from work_orders where organization_id = ?::uuid and status in " + OPEN
                        + " and target_resolution_at < now()", org));
        for (String status : List.of("NEW", "ASSIGNED", "IN_PROGRESS", "ON_HOLD", "RESOLVED", "CANCELLED")) {
            assertThat(summary.at("/statusBreakdown/" + status).asLong()).as("breakdown " + status)
                    .isEqualTo(count("select count(*) from work_orders where organization_id = ?::uuid "
                            + "and status = ?", org, status));
        }
    }

    @Test
    void solsticeDashboardIsTheSingleSeededWorkOrder() throws Exception {
        for (Persona persona : List.of(Persona.S_PLANNER, Persona.S_ADMIN)) {
            JsonNode summary = json(send(persona, get("/api/v1/dashboard/summary")));

            assertThat(summary.get("openWorkOrders").asLong()).isEqualTo(1);
            assertThat(summary.get("unassignedWorkOrders").asLong()).isZero();
            assertThat(summary.get("criticalOpenWorkOrders").asLong()).isEqualTo(1);
            assertThat(summary.at("/statusBreakdown/ASSIGNED").asLong()).isEqualTo(1);
            assertThat(summary.at("/statusBreakdown/RESOLVED").asLong()).isZero();
        }
    }


    @ParameterizedTest(name = "{0}")
    @MethodSource("planners")
    void dashboardAtRiskAndBreachedCountsAreScopedToTheCallersTenant(Persona persona) throws Exception {
        // Distinct, known, NONZERO fixtures per tenant. If either SLA query dropped its organization
        // filter, the response would be the sum of both tenants and could not equal either expectation.
        long meridianAtRisk = slaAtRiskInDb(ORG_MERIDIAN);
        long meridianBreached = slaBreachedInDb(ORG_MERIDIAN);
        long solsticeAtRisk = slaAtRiskInDb(ORG_SOLSTICE);
        long solsticeBreached = slaBreachedInDb(ORG_SOLSTICE);

        insertSlaFixtures(MERIDIAN, 3, 2, 2);   // +3 at risk, +4 breached
        insertSlaFixtures(SOLSTICE, 1, 1, 1);   // +1 at risk, +2 breached
        meridianAtRisk += 3;
        meridianBreached += 4;
        solsticeAtRisk += 1;
        solsticeBreached += 2;

        // The fixtures themselves must produce exactly the intended states (guards the fixtures).
        assertThat(slaAtRiskInDb(ORG_MERIDIAN)).as("Meridian at-risk rows").isEqualTo(meridianAtRisk);
        assertThat(slaBreachedInDb(ORG_MERIDIAN)).as("Meridian breached rows").isEqualTo(meridianBreached);
        assertThat(slaAtRiskInDb(ORG_SOLSTICE)).as("Solstice at-risk rows").isEqualTo(solsticeAtRisk);
        assertThat(slaBreachedInDb(ORG_SOLSTICE)).as("Solstice breached rows").isEqualTo(solsticeBreached);

        JsonNode summary = json(send(persona, get("/api/v1/dashboard/summary")));
        boolean meridian = persona.tenant() == MERIDIAN;
        long expectedAtRisk = meridian ? meridianAtRisk : solsticeAtRisk;
        long expectedBreached = meridian ? meridianBreached : solsticeBreached;

        assertThat(summary.get("atRiskWorkOrders").asLong()).as("%s atRiskWorkOrders", persona)
                .isPositive().isEqualTo(expectedAtRisk)
                .isNotEqualTo(meridianAtRisk + solsticeAtRisk);
        assertThat(summary.get("breachedWorkOrders").asLong()).as("%s breachedWorkOrders", persona)
                .isPositive().isEqualTo(expectedBreached)
                .isNotEqualTo(meridianBreached + solsticeBreached);
    }

    @Test
    void creatingWorkOrdersAndSlaFixturesInOneTenantDoesNotMoveTheOtherTenantsDashboard() throws Exception {
        JsonNode meridianBefore = json(send(Persona.M_PLANNER, get("/api/v1/dashboard/summary")));
        JsonNode solsticeBefore = json(send(Persona.S_PLANNER, get("/api/v1/dashboard/summary")));

        MvcResult created = send(Persona.S_PLANNER, jsonPost("/api/v1/work-orders",
                createWorkOrderBody(SOLSTICE.site(), null, "CRITICAL")));
        assertThat(created.getResponse().getStatus()).isEqualTo(201);
        // Deliberately move Solstice's SLA counters: +2 at risk, +3 breached (5 open rows, all IN_PROGRESS).
        int fixtures = insertSlaFixtures(SOLSTICE, 2, 1, 2);

        JsonNode meridianAfter = json(send(Persona.M_PLANNER, get("/api/v1/dashboard/summary")));
        JsonNode solsticeAfter = json(send(Persona.S_PLANNER, get("/api/v1/dashboard/summary")));

        assertThat(solsticeAfter.get("openWorkOrders").asLong())
                .isEqualTo(solsticeBefore.get("openWorkOrders").asLong() + 1 + fixtures);
        assertThat(solsticeAfter.get("criticalOpenWorkOrders").asLong())
                .isEqualTo(solsticeBefore.get("criticalOpenWorkOrders").asLong() + 1);
        assertThat(solsticeAfter.at("/statusBreakdown/NEW").asLong())
                .isEqualTo(solsticeBefore.at("/statusBreakdown/NEW").asLong() + 1);
        assertThat(solsticeAfter.get("atRiskWorkOrders").asLong())
                .isEqualTo(solsticeBefore.get("atRiskWorkOrders").asLong() + 2);
        assertThat(solsticeAfter.get("breachedWorkOrders").asLong())
                .isEqualTo(solsticeBefore.get("breachedWorkOrders").asLong() + 3);

        for (String field : List.of("openWorkOrders", "overdueWorkOrders", "unassignedWorkOrders",
                "criticalOpenWorkOrders", "atRiskWorkOrders", "breachedWorkOrders")) {
            assertThat(meridianAfter.get(field).asLong()).as("Meridian " + field)
                    .isEqualTo(meridianBefore.get(field).asLong());
        }
        assertThat(meridianAfter.get("statusBreakdown")).isEqualTo(meridianBefore.get("statusBreakdown"));
    }
    // ---- SLA paths -----------------------------------------------------------------------

    @ParameterizedTest(name = "{0}")
    @MethodSource("planners")
    void slaPolicyListContainsOnlyTheCallersTenant(Persona persona) throws Exception {
        JsonNode policies = json(send(persona, get("/api/v1/sla-policies")));

        assertThat(idsOf(policies)).isNotEmpty().containsExactlyInAnyOrderElementsOf(jdbc.queryForList(
                "select id::text from sla_policies where organization_id = ?::uuid", String.class,
                persona.tenant().orgId()));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("admins")
    void foreignSlaPolicyCannotBeUpdated(Persona admin) throws Exception {
        String foreignPolicy = admin.other().policy();
        Map<String, Object> before = jdbc.queryForMap(
                "select name, response_minutes, resolution_minutes, active, updated_at from sla_policies "
                        + "where id = ?::uuid", foreignPolicy);

        MvcResult foreign = send(admin, jsonPut("/api/v1/sla-policies/" + foreignPolicy, policyBody("Hijacked")));
        MvcResult missing = send(admin, jsonPut("/api/v1/sla-policies/" + MISSING_ID, policyBody("Hijacked")));

        assertThat(foreign.getResponse().getStatus()).isEqualTo(404);
        assertThat(errorShape(foreign, foreignPolicy)).isEqualTo(errorShape(missing, MISSING_ID));
        assertThat(jdbc.queryForMap(
                "select name, response_minutes, resolution_minutes, active, updated_at from sla_policies "
                        + "where id = ?::uuid", foreignPolicy)).isEqualTo(before);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("admins")
    void slaPolicyForAForeignSiteIsNotFoundAndCreatesNothing(Persona admin) throws Exception {
        long before = count("select count(*) from sla_policies");
        String bodyForeign = "{\"name\":\"Foreign site\",\"siteId\":\"" + admin.other().site()
                + "\",\"priority\":\"LOW\",\"responseMinutes\":10,\"resolutionMinutes\":20,\"businessHoursOnly\":false}";
        String bodyMissing = bodyForeign.replace(admin.other().site(), MISSING_ID);

        MvcResult foreign = send(admin, jsonPost("/api/v1/sla-policies", bodyForeign));
        MvcResult missing = send(admin, jsonPost("/api/v1/sla-policies", bodyMissing));

        assertThat(foreign.getResponse().getStatus()).isEqualTo(404);
        assertThat(errorShape(foreign, admin.other().site())).isEqualTo(errorShape(missing, MISSING_ID));
        assertThat(count("select count(*) from sla_policies")).isEqualTo(before);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("planners")
    void slaPreviewRejectsForeignSitesAndAssetsButServesOwnOnes(Persona persona) throws Exception {
        MvcResult own = send(persona, get("/api/v1/sla-policies/preview")
                .param("siteId", persona.tenant().site()).param("priority", "HIGH"));
        assertThat(own.getResponse().getStatus()).isEqualTo(200);

        MvcResult foreignSite = send(persona, get("/api/v1/sla-policies/preview")
                .param("siteId", persona.other().site()).param("priority", "HIGH"));
        MvcResult missingSite = send(persona, get("/api/v1/sla-policies/preview")
                .param("siteId", MISSING_ID).param("priority", "HIGH"));
        assertThat(foreignSite.getResponse().getStatus()).isEqualTo(404);
        assertThat(errorShape(foreignSite, persona.other().site())).isEqualTo(errorShape(missingSite, MISSING_ID));

        MvcResult foreignAsset = send(persona, get("/api/v1/sla-policies/preview")
                .param("siteId", persona.tenant().site()).param("assetId", persona.other().asset())
                .param("priority", "HIGH"));
        MvcResult missingAsset = send(persona, get("/api/v1/sla-policies/preview")
                .param("siteId", persona.tenant().site()).param("assetId", MISSING_ID).param("priority", "HIGH"));
        assertThat(foreignAsset.getResponse().getStatus()).isEqualTo(404);
        assertThat(errorShape(foreignAsset, persona.other().asset())).isEqualTo(errorShape(missingAsset, MISSING_ID));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("planners")
    void newWorkOrdersSnapshotAPolicyOfTheCallersOwnTenant(Persona persona) throws Exception {
        MvcResult created = send(persona, jsonPost("/api/v1/work-orders",
                createWorkOrderBody(persona.tenant().site(), null, "CRITICAL")));

        assertThat(created.getResponse().getStatus()).isEqualTo(201);
        String policyId = json(created).at("/sla/policyId").asText();
        assertThat(policyId).isNotBlank();
        assertThat(jdbc.queryForObject("select organization_id::text from sla_policies where id = ?::uuid",
                String.class, policyId)).isEqualTo(persona.tenant().orgId());
    }

    // ---- helpers -------------------------------------------------------------------------
    /** Independent oracle for the dashboard's at-risk count (same rules as the product, written as plain SQL). */
    private long slaAtRiskInDb(String orgId) {
        return count("select count(*) from work_orders where organization_id = ?::uuid and status in " + OPEN
                + " and target_resolution_at >= now()"
                + " and (first_response_at is not null or response_due_at is null or response_due_at >= now())"
                + " and (resolution_at_risk_at <= now()"
                + "      or (first_response_at is null and response_at_risk_at <= now()))", orgId);
    }

    /** Independent oracle for the dashboard's breached count. */
    private long slaBreachedInDb(String orgId) {
        return count("select count(*) from work_orders where organization_id = ?::uuid and status in " + OPEN
                + " and (target_resolution_at < now()"
                + "      or (first_response_at is null and response_due_at < now()))", orgId);
    }

    /**
     * Inserts open work orders whose SLA state is known, plus one RESOLVED overdue decoy that must never
     * be counted. Every timestamp is at least an hour away from "now", so the result cannot flip while
     * the test runs. Returns the number of OPEN rows added.
     */
    private int insertSlaFixtures(Tenant tenant, int atRisk, int breachedByResolution, int breachedByResponse) {
        String now = "CURRENT_TIMESTAMP";
        // kind, code, count, status, target, firstResponseAt, responseDueAt, responseAtRiskAt, resolutionAtRiskAt
        insertSlaFixture(tenant, 1, "AT-RISK", atRisk, "IN_PROGRESS",
                now + " + INTERVAL '2 days'", now + " - INTERVAL '1 day'", now + " - INTERVAL '20 hours'",
                now + " - INTERVAL '22 hours'", now + " - INTERVAL '1 hour'");
        insertSlaFixture(tenant, 2, "BREACH-RESOLUTION", breachedByResolution, "IN_PROGRESS",
                now + " - INTERVAL '1 hour'", now + " - INTERVAL '1 day'", "NULL", "NULL", "NULL");
        insertSlaFixture(tenant, 3, "BREACH-RESPONSE", breachedByResponse, "IN_PROGRESS",
                now + " + INTERVAL '2 days'", "NULL", now + " - INTERVAL '2 hours'",
                now + " - INTERVAL '3 hours'", now + " + INTERVAL '1 day'");
        insertSlaFixture(tenant, 4, "DECOY-CLOSED", 1, "RESOLVED",
                now + " - INTERVAL '1 day'", now + " - INTERVAL '2 days'", now + " - INTERVAL '2 days'",
                now + " - INTERVAL '2 days'", now + " - INTERVAL '2 days'");
        return atRisk + breachedByResolution + breachedByResponse;
    }

    private void insertSlaFixture(Tenant tenant, int kind, String code, int howMany, String status,
                                  String target, String firstResponseAt, String responseDueAt,
                                  String responseAtRiskAt, String resolutionAtRiskAt) {
        int tenantNo = tenant == MERIDIAN ? 1 : 2;
        for (int i = 1; i <= howMany; i++) {
            jdbc.update("insert into work_orders (id, organization_id, reference_number, title, description, "
                            + "priority, status, site_id, target_resolution_at, created_at, updated_at, version, "
                            + "first_response_at, response_due_at, response_at_risk_at, resolution_at_risk_at) "
                            + "values (?::uuid, ?::uuid, ?, ?, ?, 'HIGH', ?, ?::uuid, " + target + ", "
                            + "CURRENT_TIMESTAMP - INTERVAL '2 days', CURRENT_TIMESTAMP - INTERVAL '2 days', 0, "
                            + firstResponseAt + ", " + responseDueAt + ", " + responseAtRiskAt + ", "
                            + resolutionAtRiskAt + ")",
                    String.format("fa%06d-0000-0000-0000-%012d", tenantNo, kind * 100L + i),
                    tenant.orgId(),
                    String.format("FX-%s-%s-%d", tenant.label().substring(0, 3).toUpperCase(), code, i),
                    "SLA fixture " + code + " " + i, "Deterministic dashboard SLA fixture", status, tenant.site());
        }
    }
    private Map<String, Object> workOrderRow(String id) {
        return jdbc.queryForMap("select version, status, assigned_technician_id, updated_at "
                + "from work_orders where id = ?::uuid", id);
    }

    private String referenceNumberOf(String workOrderId) {
        return jdbc.queryForObject("select reference_number from work_orders where id = ?::uuid",
                String.class, workOrderId);
    }
}