package com.chubb.claims.common.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class WebFilterConfig {

    @Bean
    public FilterRegistrationBean<AuthStubFilter> authStubFilter(ObjectMapper objectMapper) {
        FilterRegistrationBean<AuthStubFilter> registration = new FilterRegistrationBean<>(new AuthStubFilter(objectMapper));
        registration.addUrlPatterns("/api/*");
        return registration;
    }
}
