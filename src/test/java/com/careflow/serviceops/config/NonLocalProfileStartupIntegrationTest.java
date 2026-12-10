package com.careflow.serviceops.config;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@Tag("integration")
@SpringBootTest
@ActiveProfiles("non-local")
class NonLocalProfileStartupIntegrationTest {

    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:18.6-alpine")
            .withDatabaseName("careflow_nonlocal")
            .withUsername("careflow_nl")
            .withPassword("nonlocal_" + Long.toHexString(System.nanoTime()));

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void explicitRuntimeSettings(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("jwt.secret", () -> "non-local-test-secret-0123456789-abcdef");
        registry.add("careflow.cors.allowed-origin", () -> "https://app.example.com");
    }

    @Autowired JdbcTemplate jdbc;
    @Autowired Environment env;

    private long count(String sql) {
        Long n = jdbc.queryForObject(sql, Long.class);
        return n == null ? 0 : n;
    }

    @Test
    void startsOnAnEmptyDatabaseWithSchemaAndReferenceDataButNoDemoRecords() {
        for (String table : List.of("organizations", "users", "user_roles", "service_sites", "assets",
                "technicians", "sla_policies", "sla_holidays", "work_orders", "work_order_status_history")) {
            assertThat(count("select count(*) from " + table)).as(table).isZero();
        }
        assertThat(count("select count(*) from roles")).isEqualTo(4);
        assertThat(count("select count(*) from reason_codes")).isGreaterThanOrEqualTo(10);
    }

    @Test
    void neverAppliedTheDemoMigrations() {
        assertThat(count("select count(*) from flyway_schema_history where version in ('2','4','7')")).isZero();
        assertThat(count("select count(*) from users where email like '%@careflow.local' "
                + "or email like '%solstice.local'")).isZero();
    }

    @Test
    void usesTheCleanMigrationLocationsOnly() {
        assertThat(env.getProperty("spring.flyway.locations"))
                .contains("db/baseline").doesNotContain("db/migration").doesNotContain("db/fixtures");
    }
}