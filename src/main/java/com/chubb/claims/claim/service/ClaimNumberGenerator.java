package com.chubb.claims.claim.service;

import com.chubb.claims.common.domain.Market;
import com.chubb.claims.common.domain.ProductType;
import java.time.Clock;
import java.time.ZoneOffset;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Format: {MARKET}-{PRODUCT3}-{YEAR}-{SEQ:6}, e.g. SG-MTR-2026-000123. Backed by one
 * global Postgres sequence (claim_number_seq) rather than a counter reset per
 * market/product/year - a true per-bucket reset needs locking or a retry loop for a
 * purely cosmetic requirement. Flagged as a simplification in AI_JOURNAL.md.
 */
@Component
public class ClaimNumberGenerator {

    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;

    public ClaimNumberGenerator(JdbcTemplate jdbcTemplate, Clock clock) {
        this.jdbcTemplate = jdbcTemplate;
        this.clock = clock;
    }

    public String generate(Market market, ProductType productType) {
        long seq = jdbcTemplate.queryForObject("SELECT nextval('claim_number_seq')", Long.class);
        int year = clock.instant().atZone(ZoneOffset.UTC).getYear();
        return "%s-%s-%d-%06d".formatted(market, productAbbreviation(productType), year, seq);
    }

    private String productAbbreviation(ProductType productType) {
        return switch (productType) {
            case MOTOR -> "MTR";
            case PROPERTY -> "PTY";
        };
    }
}
