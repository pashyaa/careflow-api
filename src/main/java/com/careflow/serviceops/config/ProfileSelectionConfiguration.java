package com.careflow.serviceops.config;

import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import java.util.Arrays;
import java.util.Collection;
import java.util.Optional;
import java.util.Set;

/**
 * Demo data and local defaults must never be selected implicitly. The application refuses to
 * start unless one of the supported profiles is chosen explicitly.
 */
@Configuration(proxyBeanMethods = false)
class ProfileSelectionConfiguration {

    static final Set<String> SUPPORTED = Set.of("dev", "test", "non-local");

    static Optional<String> problem(Collection<String> activeProfiles) {
        if (activeProfiles.stream().anyMatch(SUPPORTED::contains)) {
            return Optional.empty();
        }
        return Optional.of("""
                No supported Spring profile is active (active: %s). Demo data and local defaults load only \
                when a profile is selected explicitly.
                  Local development : SPRING_PROFILES_ACTIVE=dev
                                      (Maven: mvn spring-boot:run "-Dspring-boot.run.profiles=dev";
                                       IntelliJ: Run Configuration > Active profiles = dev)
                  Deployed/clean DB : SPRING_PROFILES_ACTIVE=non-local (see .env.example for required settings)
                """.formatted(activeProfiles));
    }

    @Bean
    static BeanFactoryPostProcessor profileSelectionGuard() {
        return beanFactory -> {
            Environment env = beanFactory.getBean(Environment.class);
            problem(Arrays.asList(env.getActiveProfiles())).ifPresent(message -> {
                throw new IllegalStateException(message);
            });
        };
    }
}