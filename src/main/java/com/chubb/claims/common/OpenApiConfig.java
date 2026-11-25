package com.chubb.claims.common;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {

    @Bean
    public OpenAPI claimsPlatformOpenApi() {
        return new OpenAPI().info(new Info()
                .title("Claims Platform API")
                .description("APAC motor and property claims platform - submission, assessment, "
                        + "and reporting across SG, HK, MY, TH, AU, and PH.")
                .version("v1"));
    }
}
