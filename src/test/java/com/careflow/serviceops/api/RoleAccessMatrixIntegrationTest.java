package com.careflow.serviceops.api;

import com.careflow.serviceops.support.TenantMatrixSupport;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * Role matrix: every endpoint x every role x both tenants.
 *   - allowed role  -> the success status (same-tenant success)
 *   - other role    -> 403 with the generic Forbidden problem body
 *   - no/garbage JWT -> 401 with the generic Unauthorized problem body
 *
 * Request bodies and required params are always valid, because argument binding and validation
 * run BEFORE @PreAuthorize: an invalid body would produce 400 and hide the 403 we want to see.
 */
class RoleAccessMatrixIntegrationTest extends TenantMatrixSupport {

    private static final Set<String> ANY_ROLE = Set.of(ADMIN, PLANNER, TECHNICIAN, VIEWER);
    private static final Set<String> STAFF = Set.of(ADMIN, PLANNER, TECHNICIAN);
    private static final Set<String> PLANNING = Set.of(ADMIN, PLANNER);
    private static final Set<String> ADMIN_ONLY = Set.of(ADMIN);

    record Probe(String name, Function<Tenant, MockHttpServletRequestBuilder> request,
                 Set<String> allowed, int successStatus) {
        @Override
        public String toString() {
            return name;
        }
    }

    static List<Probe> probes() {
        return List.of(
                new Probe("GET /work-orders",
                        t -> get("/api/v1/work-orders"), ANY_ROLE, 200),
                new Probe("GET /work-orders/{id}",
                        t -> get("/api/v1/work-orders/" + t.woRead()), ANY_ROLE, 200),
                new Probe("GET /work-orders/{id}/history",
                        t -> get("/api/v1/work-orders/" + t.woRead() + "/history"), ANY_ROLE, 200),
                new Probe("POST /work-orders",
                        t -> jsonPost("/api/v1/work-orders", createWorkOrderBody(t.site(), null, "HIGH")),
                        PLANNING, 201),
                new Probe("PATCH /work-orders/{id}/assignment",
                        t -> jsonPatch("/api/v1/work-orders/" + t.woAssign() + "/assignment", t.woAssignVersion(),
                                "{\"technicianId\":\"" + t.tech() + "\"}"),
                        PLANNING, 200),
                new Probe("PATCH /work-orders/{id}/status",
                        t -> jsonPatch("/api/v1/work-orders/" + t.woStatus() + "/status", t.woStatusVersion(),
                                "{\"status\":\"IN_PROGRESS\"}"),
                        STAFF, 200),
                new Probe("GET /dashboard/summary",
                        t -> get("/api/v1/dashboard/summary"), PLANNING, 200),
                new Probe("GET /reference/sites",
                        t -> get("/api/v1/reference/sites"), STAFF, 200),
                new Probe("GET /reference/assets",
                        t -> get("/api/v1/reference/assets").param("siteId", t.site()), STAFF, 200),
                new Probe("GET /reference/technicians",
                        t -> get("/api/v1/reference/technicians"), STAFF, 200),
                new Probe("GET /reference/reason-codes",
                        t -> get("/api/v1/reference/reason-codes").param("status", "RESOLVED"), STAFF, 200),
                new Probe("GET /sla-policies",
                        t -> get("/api/v1/sla-policies"), PLANNING, 200),
                new Probe("GET /sla-policies/preview",
                        t -> get("/api/v1/sla-policies/preview")
                                .param("siteId", t.site()).param("priority", "HIGH"), PLANNING, 200),
                new Probe("POST /sla-policies",
                        t -> jsonPost("/api/v1/sla-policies",
                                "{\"name\":\"Matrix policy\",\"category\":\"MATRIX\",\"priority\":\"HIGH\","
                                        + "\"responseMinutes\":10,\"resolutionMinutes\":20,"
                                        + "\"businessHoursOnly\":false,\"active\":true}"),
                        ADMIN_ONLY, 201),
                new Probe("PUT /sla-policies/{id}",
                        t -> jsonPut("/api/v1/sla-policies/" + t.policy(), policyBody("Renamed by matrix")),
                        ADMIN_ONLY, 200)
        );
    }

    static Stream<Arguments> roleGrid() {
        return probes().stream().flatMap(probe ->
                Stream.of(Persona.values()).map(persona -> Arguments.of(probe, persona)));
    }

    static Stream<Probe> allProbes() {
        return probes().stream();
    }

    @ParameterizedTest(name = "{1} -> {0}")
    @MethodSource("roleGrid")
    void roleBoundaryHoldsInBothTenants(Probe probe, Persona persona) throws Exception {
        MvcResult result = send(persona, probe.request().apply(persona.tenant()));
        int status = result.getResponse().getStatus();

        if (probe.allowed().contains(persona.role())) {
            assertThat(status).as("%s should be allowed for %s", probe.name(), persona)
                    .isEqualTo(probe.successStatus());
        } else {
            assertThat(status).as("%s should be forbidden for %s", probe.name(), persona).isEqualTo(403);
            assertThat(json(result).get("title").asText()).isEqualTo("Forbidden");
            assertThat(json(result).get("detail").asText())
                    .isEqualTo("You do not have permission to perform this action.");
        }
    }

    @ParameterizedTest(name = "no token -> {0}")
    @MethodSource("allProbes")
    void missingCredentialsGet401(Probe probe) throws Exception {
        MvcResult result = send(null, probe.request().apply(MERIDIAN));

        assertThat(result.getResponse().getStatus()).isEqualTo(401);
        assertThat(json(result).get("title").asText()).isEqualTo("Unauthorized");
    }

    @ParameterizedTest(name = "garbage token -> {0}")
    @MethodSource("allProbes")
    void malformedTokenGets401(Probe probe) throws Exception {
        MvcResult result = send(null, probe.request().apply(MERIDIAN).header("Authorization", "Bearer not-a-jwt"));

        assertThat(result.getResponse().getStatus()).isEqualTo(401);
        assertThat(json(result).get("title").asText()).isEqualTo("Unauthorized");
    }
}