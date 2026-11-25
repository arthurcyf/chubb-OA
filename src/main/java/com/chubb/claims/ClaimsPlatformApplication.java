package com.chubb.claims;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class ClaimsPlatformApplication {

    public static void main(String[] args) {
        SpringApplication.run(ClaimsPlatformApplication.class, args);
    }
}
