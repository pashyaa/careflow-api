package com.careflow.serviceops.api;

import com.careflow.serviceops.support.TenantMatrixSupport;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.test.web.servlet.MvcResult;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * BUG-306: GET /reference/assets must use the same active tenant-site contract as work-order
 * creation. Inactive, missing and foreign sites are indistinguishable 404s.
 */
class ReferenceAssetsSiteContractIntegrationTest extends TenantMatrixSupport {

    private static final String ACTIVE_SITE = "10000000-0000-0000-0000-0000000009a1";
    private static final String INACTIVE_SITE = "10000000-0000-0000-0000-0000000009a2";
    private static final String FOREIGN_INACTIVE_SITE = "10000000-0000-0000-0000-0000000009a3";

    private static final String ASSET_OPERATIONAL = "20000000-0000-0000-0000-0000000009a1";
    private static final String ASSET_OUT_OF_SERVICE = "20000000-0000-0000-0000-0000000009a2";
    private static final String ASSET_RETIRED = "20000000-0000-0000-0000-0000000009a3";
    private static final String ASSET_IN_INACTIVE_SITE = "20000000-0000-0000-0000-0000000009a4";

    enum Staff {
        M_ADMIN(Persona.M_ADMIN), M_PLANNER(Persona.M_PLANNER), M_TECH(Persona.M_TECH),
        S_ADMIN(Persona.S_ADMIN), S_PLANNER(Persona.S_PLANNER), S_TECH(Persona.S_TECH);

        final Persona persona;

        Staff(Persona persona) {
            this.persona = persona;
        }
    }

    // ---- eligible assets for an active site ------------------------------------------------

    @ParameterizedTest(name = "{0}")
    @EnumSource(Staff.class)
    void activeSiteListsEligibleAssetsAndExcludesRetiredOnes(Staff staff) throws Exception {
        Persona persona = staff.persona;
        String org = persona.tenant().orgId();
        insertSite(ACTIVE_SITE, org, "ACT-" + staff.ordinal(), true);
        insertAsset(ASSET_OPERATIONAL, org, ACTIVE_SITE, "ACT-OP-1", "OPERATIONAL");
        insertAsset(ASSET_OUT_OF_SERVICE, org, ACTIVE_SITE, "ACT-OOS-1", "OUT_OF_SERVICE");
        insertAsset(ASSET_RETIRED, org, ACTIVE_SITE, "ACT-RET-1", "RETIRED");

        MvcResult result = send(persona, get("/api/v1/reference/assets").param("siteId", ACTIVE_SITE));

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        Set<String> ids = idsOf(json(result));
        assertThat(ids).containsExactlyInAnyOrder(ASSET_OPERATIONAL, ASSET_OUT_OF_SERVICE);
        assertThat(ids).doesNotContain(ASSET_RETIRED);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(Staff.class)
    void seededActiveSiteStillWorks(Staff staff) throws Exception {
        Persona persona = staff.persona;

        MvcResult result = send(persona, get("/api/v1/reference/assets").param("siteId", persona.tenant().site()));

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(idsOf(json(result))).contains(persona.tenant().asset());
    }

    // ---- inactive / missing / foreign are equivalent 404s ----------------------------------

    @ParameterizedTest(name = "{0}")
    @EnumSource(Staff.class)
    void inactiveMissingAndForeignSitesAreEquivalent404s(Staff staff) throws Exception {
        Persona persona = staff.persona;
        insertSite(INACTIVE_SITE, persona.tenant().orgId(), "INACT-1", false);
        insertAsset(ASSET_IN_INACTIVE_SITE, persona.tenant().orgId(), INACTIVE_SITE, "INACT-A-1", "OPERATIONAL");
        // An inactive site that belongs to the OTHER tenant is also "foreign".
        insertSite(FOREIGN_INACTIVE_SITE, persona.other().orgId(), "FINACT-1", false);

        MvcResult inactive = assets(persona, INACTIVE_SITE);
        MvcResult missing = assets(persona, MISSING_ID);
        MvcResult foreignActive = assets(persona, persona.other().site());
        MvcResult foreignInactive = assets(persona, FOREIGN_INACTIVE_SITE);

        assertThat(inactive.getResponse().getStatus()).isEqualTo(404);
        String expected = errorShape(missing, MISSING_ID);
        assertThat(missing.getResponse().getStatus()).isEqualTo(404);
        assertThat(errorShape(inactive, INACTIVE_SITE)).isEqualTo(expected);
        assertThat(errorShape(foreignActive, persona.other().site())).isEqualTo(expected);
        assertThat(errorShape(foreignInactive, FOREIGN_INACTIVE_SITE)).isEqualTo(expected);

        // No asset data may leak through the 404 body.
        assertThat(inactive.getResponse().getContentAsString())
                .doesNotContain(ASSET_IN_INACTIVE_SITE).doesNotContain("INACT-A-1");
    }

    @Test
    void deactivatingASiteTurnsItsAssetListIntoA404() throws Exception {
        Persona planner = Persona.M_PLANNER;
        assertThat(assets(planner, planner.tenant().site()).getResponse().getStatus()).isEqualTo(200);

        jdbc.update("update service_sites set active = false where id = ?::uuid", planner.tenant().site());

        MvcResult after = assets(planner, planner.tenant().site());
        assertThat(after.getResponse().getStatus()).isEqualTo(404);
        assertThat(errorShape(after, planner.tenant().site()))
                .isEqualTo(errorShape(assets(planner, MISSING_ID), MISSING_ID));
    }

    // ---- parity with work order creation ---------------------------------------------------

    @Test
    void assetOptionsAndWorkOrderCreationRejectAnInactiveSiteIdentically() throws Exception {
        Persona planner = Persona.M_PLANNER;
        insertSite(INACTIVE_SITE, planner.tenant().orgId(), "INACT-1", false);

        MvcResult options = assets(planner, INACTIVE_SITE);
        MvcResult create = send(planner, jsonPost("/api/v1/work-orders",
                createWorkOrderBody(INACTIVE_SITE, null, "HIGH")));

        assertThat(options.getResponse().getStatus()).isEqualTo(404);
        assertThat(create.getResponse().getStatus()).isEqualTo(404);
        JsonNode optionsBody = json(options);
        JsonNode createBody = json(create);
        assertThat(optionsBody.path("title").asText()).isEqualTo(createBody.path("title").asText());
        assertThat(optionsBody.path("type").asText()).isEqualTo(createBody.path("type").asText());
        assertThat(optionsBody.path("detail").asText()).isEqualTo(createBody.path("detail").asText());
    }

    // ---- helpers ---------------------------------------------------------------------------

    private MvcResult assets(Persona persona, String siteId) throws Exception {
        return send(persona, get("/api/v1/reference/assets").param("siteId", siteId));
    }

    private void insertSite(String id, String orgId, String code, boolean active) {
        jdbc.update("insert into service_sites (id, organization_id, site_code, name, customer_name, "
                        + "address_line_1, city, state, postal_code, active, created_at, updated_at) "
                        + "values (?::uuid, ?::uuid, ?, ?, 'Test Customer', '1 Test Road', 'Nagpur', "
                        + "'Maharashtra', '440001', ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                id, orgId, code, "Test site " + code, active);
    }

    private void insertAsset(String id, String orgId, String siteId, String tag, String status) {
        jdbc.update("insert into assets (id, organization_id, asset_tag, name, category, status, site_id, "
                        + "created_at, updated_at) "
                        + "values (?::uuid, ?::uuid, ?, ?, 'HVAC', ?, ?::uuid, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                id, orgId, tag, "Asset " + tag, status, siteId);
    }
}