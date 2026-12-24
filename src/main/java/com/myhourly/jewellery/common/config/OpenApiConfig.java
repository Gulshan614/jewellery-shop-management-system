package com.myhourly.jewellery.common.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Swagger UI / OpenAPI description of the REST API. Adds the JWT "Authorize" button:
 * log in with POST /api/auth/login, then paste the accessToken there.
 */
@Configuration
public class OpenApiConfig {

    private static final String BEARER = "bearerAuth";

    @Bean
    public OpenAPI jewelleryShopOpenApi() {
        return new OpenAPI()
                .info(new Info()
                        .title("Jewellery Shop Management API")
                        .version("v1")
                        .description("Backend API for the jewellery shop. Log in with POST /api/auth/login, "
                                + "click Authorize and paste the accessToken. Roles: ADMIN, SALES_STAFF."))
                .components(new Components().addSecuritySchemes(BEARER, new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat("JWT")))
                .addSecurityItem(new SecurityRequirement().addList(BEARER));
    }
}
