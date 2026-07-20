package com.itrhelper;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Entry point for the ITR-2 Helper / Cheat-Sheet Generator.
 *
 * This is a single, self-contained Spring Boot app. It serves:
 *  - the static frontend (src/main/resources/static/index.html)
 *  - a REST API (see {@link com.itrhelper.controller.FilingController})
 *    that accepts uploaded financial documents, runs them through the
 *    parser + mapping pipeline, and returns / exports the ITR-2 cheat sheet.
 *
 * Run with: mvn spring-boot:run
 * Then open: http://localhost:8080
 */
@SpringBootApplication
public class ItrHelperApplication {
    public static void main(String[] args) {
        SpringApplication.run(ItrHelperApplication.class, args);
    }
}
