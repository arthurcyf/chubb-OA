package com.chubb.claims.common.idempotency;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Deletes idempotency keys older than the retention window (24 hours by default), so the
 * table doesn't grow forever. A key only needs to live as long as a client might
 * reasonably retry. After that, a request with the same key is treated as brand new.
 *
 * Safe with several app instances: concurrent DELETEs of the same expired rows just
 * delete nothing on the instances that lose the race. It never touches a key whose
 * request is still in progress, because those rows are seconds old, not a day.
 */
@Component
public class IdempotencyKeyCleanup {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyKeyCleanup.class);

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final Duration retention;

    public IdempotencyKeyCleanup(JdbcTemplate jdbc, Clock clock,
                                 @Value("${claims.idempotency.retention}") Duration retention) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.retention = retention;
    }

    @Scheduled(fixedDelayString = "${claims.idempotency.cleanup-interval-ms}")
    public void runScheduledCleanup() {
        purgeExpired();
    }

    /** Deletes every key created before now minus the retention window. Returns how many were removed. */
    public int purgeExpired() {
        Instant cutoff = clock.instant().minus(retention);
        int deleted = jdbc.update("DELETE FROM idempotency_key WHERE created_at < ?", Timestamp.from(cutoff));
        if (deleted > 0) {
            log.info("Purged {} idempotency keys created before {}", deleted, cutoff);
        }
        return deleted;
    }
}
