package com.chubb.claims.reporting.repository;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Hand-written SQL over the claim tables via JdbcTemplate - never a claim-module
 * repository or entity. That's what keeps "no separate read model, but splittable later"
 * honest: pointing these queries at a replica or a projection touches only this class.
 * Optional filters use "CAST(:p AS type) IS NULL OR col = ..." because Postgres can't
 * infer the type of a bare null parameter.
 */
@Repository
public class ReportingRepository {

    private static final String OPEN = "c.status NOT IN ('SETTLED', 'REJECTED', 'WITHDRAWN')";

    private final NamedParameterJdbcTemplate jdbc;

    public ReportingRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record ExposureRow(String currency, long openCount, BigDecimal openReserve, BigDecimal paid) {
    }

    public record HandlerStatusCount(UUID handlerId, String handlerName, String status, long count) {
    }

    public record PerformanceRow(long closedCount, Double avgCycleDays, long approvedCount, long rejectedCount) {
    }

    public List<ExposureRow> exposure(String market, String productType) {
        String sql = """
                SELECT c.currency,
                       COUNT(*)                             AS open_count,
                       COALESCE(SUM(cur_reserve.amount), 0) AS open_reserve,
                       COALESCE(SUM(paid.total_paid), 0)    AS paid
                FROM claim c
                LEFT JOIN LATERAL (
                    SELECT re.amount FROM reserve_entry re
                    WHERE re.claim_id = c.id AND re.reserve_type = 'INDEMNITY'
                    ORDER BY re.set_at DESC LIMIT 1
                ) cur_reserve ON true
                LEFT JOIN (
                    SELECT claim_id, SUM(amount) AS total_paid FROM payment GROUP BY claim_id
                ) paid ON paid.claim_id = c.id
                WHERE %s
                  AND (CAST(:market AS varchar) IS NULL OR c.market = CAST(:market AS varchar))
                  AND (CAST(:productType AS varchar) IS NULL OR c.product_type = CAST(:productType AS varchar))
                GROUP BY c.currency
                ORDER BY c.currency
                """.formatted(OPEN);
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("market", market)
                .addValue("productType", productType);
        return jdbc.query(sql, params, (rs, i) -> new ExposureRow(rs.getString("currency").trim(),
                rs.getLong("open_count"), rs.getBigDecimal("open_reserve"), rs.getBigDecimal("paid")));
    }

    /** One row per (handler, open status); a handler with no open claims yields one row with a null status. */
    public List<HandlerStatusCount> openClaimsByHandlerAndStatus(UUID teamId) {
        String sql = """
                SELECT h.id AS handler_id, p.name AS handler_name, c.status, COUNT(c.id) AS count
                FROM handler h
                JOIN party p ON p.id = h.party_id
                LEFT JOIN claim c ON c.assigned_handler_id = h.id AND %s
                WHERE h.role = 'HANDLER'
                  AND (CAST(:teamId AS uuid) IS NULL OR h.team_id = CAST(:teamId AS uuid))
                GROUP BY h.id, p.name, c.status
                ORDER BY p.name, c.status
                """.formatted(OPEN);
        MapSqlParameterSource params = new MapSqlParameterSource("teamId", uuidParam(teamId));
        return jdbc.query(sql, params, (rs, i) -> new HandlerStatusCount(rs.getObject("handler_id", UUID.class),
                rs.getString("handler_name"), rs.getString("status"), rs.getLong("count")));
    }

    /** Open claims past their SLA due date, per assigned handler (unassigned breaches are keyed by null). */
    public Map<UUID, Long> slaBreachesByHandler(UUID teamId, Instant now) {
        String sql = """
                SELECT c.assigned_handler_id, COUNT(*) AS breaches
                FROM claim c
                WHERE c.sla_due_at < :now AND %s
                  AND (CAST(:teamId AS uuid) IS NULL OR c.team_id = CAST(:teamId AS uuid))
                GROUP BY c.assigned_handler_id
                """.formatted(OPEN);
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("teamId", uuidParam(teamId))
                .addValue("now", timestampParam(now));
        Map<UUID, Long> result = new HashMap<>();
        jdbc.query(sql, params, rs -> {
            result.put(rs.getObject("assigned_handler_id", UUID.class), rs.getLong("breaches"));
        });
        return result;
    }

    /**
     * Closed = SETTLED or REJECTED. The closing moment is the status-history row that moved
     * the claim into its terminal status, and cycle time runs from reported_at - see
     * AI_JOURNAL.md for why this replaced the spec's updated_at - created_at.
     */
    public PerformanceRow performance(UUID teamId, Instant fromInclusive, Instant toExclusive) {
        String sql = """
                WITH closed AS (
                    SELECT c.id, c.status, c.reported_at, MAX(h.occurred_at) AS closed_at
                    FROM claim c
                    JOIN claim_status_history h ON h.claim_id = c.id AND h.to_status = c.status
                    WHERE c.status IN ('SETTLED', 'REJECTED')
                      AND (CAST(:teamId AS uuid) IS NULL OR c.team_id = CAST(:teamId AS uuid))
                    GROUP BY c.id, c.status, c.reported_at
                )
                SELECT COUNT(*)                                                      AS closed_count,
                       AVG(EXTRACT(EPOCH FROM (closed_at - reported_at)) / 86400.0) AS avg_cycle_days,
                       COUNT(*) FILTER (WHERE status = 'SETTLED')                    AS approved_count,
                       COUNT(*) FILTER (WHERE status = 'REJECTED')                   AS rejected_count
                FROM closed
                WHERE closed_at >= :from AND closed_at < :to
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("teamId", uuidParam(teamId))
                .addValue("from", timestampParam(fromInclusive))
                .addValue("to", timestampParam(toExclusive));
        return jdbc.queryForObject(sql, params, (rs, i) -> new PerformanceRow(rs.getLong("closed_count"),
                rs.getObject("avg_cycle_days") == null ? null : rs.getDouble("avg_cycle_days"),
                rs.getLong("approved_count"), rs.getLong("rejected_count")));
    }

    private static String uuidParam(UUID value) {
        return value == null ? null : value.toString();
    }

    private static OffsetDateTime timestampParam(Instant value) {
        return OffsetDateTime.ofInstant(value, ZoneOffset.UTC);
    }
}
