package com.careflow.serviceops.config;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NonLocalSettingsTest {

    private static Map<String, Object> valid() {
        Map<String, Object> m = new HashMap<>();
        m.put("spring.datasource.url", "jdbc:postgresql://db:5432/careflow");
        m.put("spring.datasource.username", "app");
        m.put("spring.datasource.password", "S3cure-pass-xyz");
        m.put("jwt.secret", "0123456789abcdef0123456789abcdef-prod");
        m.put("jwt.expiration", "900000");
        m.put("careflow.cors.allowed-origin", "https://app.example.com");
        return m;
    }

    private static List<String> problems(Map<String, Object> m, String... profiles) {
        return NonLocalSettings.problems(k -> m.get(k) == null ? null : m.get(k).toString(), List.of(profiles));
    }

    private static List<String> with(String key, String value) {
        Map<String, Object> m = valid();
        m.put(key, value);
        return problems(m, "non-local");
    }

    @Test
    void validSettingsPass() {
        assertThat(problems(valid(), "non-local")).isEmpty();
    }

    @Test
    void everyMissingSettingIsReportedAtOnce() {
        assertThat(problems(new HashMap<>(), "non-local")).hasSize(6);
    }

    @Test
    void rejectsWeakOrDevelopmentSecrets() {
        assertThat(with("jwt.secret", "short")).hasSize(1);
        assertThat(with("jwt.secret", "dev-only-secret-please-override-me-32chars-min")).hasSize(1);
    }

    @Test
    void rejectsDevelopmentDatabasePassword() {
        assertThat(with("spring.datasource.password", "careflow")).hasSize(1);
        assertThat(with("spring.datasource.password", "   ")).hasSize(1);
    }

    @Test
    void rejectsUnsafeCorsOrigins() {
        assertThat(with("careflow.cors.allowed-origin", "*")).hasSize(1);
        assertThat(with("careflow.cors.allowed-origin", "https://app.example.com/")).hasSize(1);
        assertThat(with("careflow.cors.allowed-origin", "https://app.example.com/x")).hasSize(1);
        assertThat(with("careflow.cors.allowed-origin", "app.example.com")).hasSize(1);
    }

    @Test
    void rejectsBadJdbcUrlAndExpiry() {
        assertThat(with("spring.datasource.url", "mysql://x")).hasSize(1);
        assertThat(with("jwt.expiration", "abc")).hasSize(1);
        assertThat(with("jwt.expiration", "10")).hasSize(1);
    }

    @Test
    void rejectsCombiningWithDevOrTest() {
        assertThat(problems(valid(), "non-local", "dev")).hasSize(1);
        assertThat(problems(valid(), "non-local", "test")).hasSize(1);
    }

    @Test
    void contextFailsFastBeforeAnyOtherBeanWhenSettingsAreMissing() {
        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext()) {
            ctx.getEnvironment().setActiveProfiles("non-local");
            ctx.register(NonLocalSettingsConfiguration.class);
            assertThatThrownBy(ctx::refresh)
                    .hasStackTraceContaining("Refusing to start with profile 'non-local'")
                    .hasStackTraceContaining("CAREFLOW_JWT_SECRET")
                    .hasStackTraceContaining("DB_URL");
        }
    }

    @Test
    void contextStartsWhenSettingsAreValid() {
        try (AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext()) {
            ctx.getEnvironment().setActiveProfiles("non-local");
            ctx.getEnvironment().getPropertySources().addFirst(new MapPropertySource("t", valid()));
            ctx.register(NonLocalSettingsConfiguration.class);
            ctx.refresh();
            assertThat(ctx.isActive()).isTrue();
        }
    }
}