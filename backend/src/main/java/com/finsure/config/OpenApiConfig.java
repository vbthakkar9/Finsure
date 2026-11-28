package com.finsure.config;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI finsureOpenApi(@Value("${server.servlet.session.cookie.name:FINSURE_SESSION}") String cookieName) {
        return new OpenAPI()
                .info(new Info()
                        .title("Finsure API")
                        .version("v1")
                        .description("""
                                Finsure healthcare ERP. Authentication uses a server-side session cookie \
                                obtained from POST /api/v1/auth/login. Business context is requested with the \
                                X-Organization-Id, X-Company-Id and X-Store-Id headers and is always validated \
                                against the database."""))
                .components(new Components().addSecuritySchemes("sessionCookie",
                        new SecurityScheme().type(SecurityScheme.Type.APIKEY).in(SecurityScheme.In.COOKIE).name(cookieName)))
                .addSecurityItem(new SecurityRequirement().addList("sessionCookie"));
    }
}
