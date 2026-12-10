package com.careflow.serviceops.config;

import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;

import java.util.Arrays;
import java.util.List;

@Configuration(proxyBeanMethods = false)
@Profile("non-local")
class NonLocalSettingsConfiguration {

    @Bean
    static BeanFactoryPostProcessor nonLocalSettingsValidator() {
        return beanFactory -> {
            Environment env = beanFactory.getBean(Environment.class);
            List<String> problems = NonLocalSettings.problems(
                    env::getProperty, Arrays.asList(env.getActiveProfiles()));
            if (!problems.isEmpty()) {
                throw new IllegalStateException(
                        "Refusing to start with profile 'non-local'. Fix these settings:\n - "
                                + String.join("\n - ", problems));
            }
        };
    }
}