package com.careflow.serviceops.config;

import com.careflow.serviceops.support.AbstractPostgresIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;

import static org.assertj.core.api.Assertions.assertThat;

class DevTestFixturesBootIntegrationTest extends AbstractPostgresIntegrationTest {

    @Autowired Environment env;

    private long count(String sql) {
        Long n = jdbc.queryForObject(sql, Long.class);
        return n == null ? 0 : n;
    }

    @Test
    void testProfileBootsWithFixtures() {
        assertThat(env.getActiveProfiles()).contains("test");
        assertThat(count("select count(*) from organizations")).isGreaterThanOrEqualTo(2);
        assertThat(count("select count(*) from users where email = 'planner.pat@careflow.local'")).isEqualTo(1);
        assertThat(count("select count(*) from work_orders")).isGreaterThanOrEqualTo(7);
        assertThat(count("select count(*) from flyway_schema_history where version in ('2','4','7')")).isEqualTo(3);
    }
}