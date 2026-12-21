package com.careflow.serviceops.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.responses.ApiResponse;
import org.springdoc.core.customizers.OpenApiCustomizer;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    private static final String BEARER_SCHEME_NAME = "bearerAuth";

    @Bean
    public OpenAPI careflowOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("CareFlow API")
                        .version("v1")
                        .description("Field-service work order and SLA operations API. Mutating work-order calls need "
                                + "If-Match with the work order version (ETag). Errors are Problem Details."))
                .addSecurityItem(new SecurityRequirement().addList(BEARER_SCHEME_NAME))
                .components(new Components()
                        .addSecuritySchemes(BEARER_SCHEME_NAME, new SecurityScheme()
                                .name(BEARER_SCHEME_NAME)
                                .type(SecurityScheme.Type.HTTP)
                                .scheme("bearer")
                                .bearerFormat("JWT")
                                .description("Paste the token returned by POST /api/v1/auth/login (without the 'Bearer ' prefix)")));
    }


    @Bean
    public OpenApiCustomizer commonErrorResponses() {
        return openApi -> openApi.getPaths().forEach((path, item) -> {
            if (path.endsWith("/auth/login")) return;
            item.readOperations().forEach(operation -> {
                operation.getResponses().addApiResponse("401",
                        new ApiResponse().description("Missing, invalid or expired token (Problem Details)"));
                operation.getResponses().addApiResponse("403",
                        new ApiResponse().description("The caller's role may not use this endpoint (Problem Details)"));
            });
        });
    }
}