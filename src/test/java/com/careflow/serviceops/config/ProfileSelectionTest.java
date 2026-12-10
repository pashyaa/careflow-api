package com.careflow.serviceops.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProfileSelectionTest {

    private static AnnotationConfigApplicationContext contextWith(String... profiles) {
        AnnotationConfigApplicationContext ctx = new AnnotationConfigApplicationContext();
        ctx.getEnvironment().setActiveProfiles(profiles);   // overrides any SPRING_PROFILES_ACTIVE on the machine
        ctx.register(ProfileSelectionConfiguration.class);
        return ctx;
    }

    @Test
    void refusesToStartWhenNoProfileIsSelected() {
        try (AnnotationConfigApplicationContext ctx = contextWith()) {
            assertThatThrownBy(ctx::refresh)
                    .hasStackTraceContaining("No supported Spring profile is active")
                    .hasStackTraceContaining("SPRING_PROFILES_ACTIVE=dev");
        }
    }

    @Test
    void refusesToStartWithOnlyAnUnsupportedProfile() {
        try (AnnotationConfigApplicationContext ctx = contextWith("staging")) {
            assertThatThrownBy(ctx::refresh).hasStackTraceContaining("No supported Spring profile is active");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"dev", "test", "non-local"})
    void startsWhenASupportedProfileIsSelected(String profile) {
        try (AnnotationConfigApplicationContext ctx = contextWith(profile)) {
            ctx.refresh();
            assertThat(ctx.isActive()).isTrue();
        }
    }
}