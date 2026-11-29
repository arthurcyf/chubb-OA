package com.chubb.claims.common.idempotency;

import com.chubb.claims.common.error.BadRequestException;
import com.chubb.claims.common.error.BusinessRuleViolationException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Generic store behind the Idempotency-Key header. Knows nothing about claims, so any
 * endpoint can reuse it. The caller's flow, all inside one business transaction:
 *
 * <ol>
 *   <li>{@link #tryReserve} inserts the key row. It returns false if the key already exists.</li>
 *   <li>If it returned true, the caller does its work, then calls {@link #complete} to save the response.</li>
 *   <li>If it returned false, the caller returns {@link #replay} instead of doing the work again.</li>
 * </ol>
 *
 * Because the key row is written in the same transaction as the work, they commit or roll back
 * together. A request that fails (say, a 422 business rule) leaves no key behind, so the client
 * can fix the request and retry with the same key.
 *
 * MANDATORY propagation enforces that rule, the same way OutboxWriter does.
 */
@Component
public class IdempotencyStore {

    static final int MAX_KEY_LENGTH = 100;

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public IdempotencyStore(JdbcTemplate jdbc, ObjectMapper objectMapper, Clock clock) {
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    public static void validateKey(String key) {
        if (key.isBlank() || key.length() > MAX_KEY_LENGTH) {
            throw new BadRequestException("INVALID_IDEMPOTENCY_KEY",
                    "Idempotency-Key must be 1 to " + MAX_KEY_LENGTH + " characters.");
        }
    }

    /**
     * SHA-256 of the operation name plus the request serialised as JSON. Hashing the parsed
     * request, not the raw bytes, means whitespace or field order in the client's JSON doesn't
     * matter. Including the operation means the same key reused on a different endpoint counts
     * as a mismatch rather than replaying the wrong response.
     */
    public String hash(String operation, Object request) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(operation.getBytes(StandardCharsets.UTF_8));
            digest.update((byte) 0);
            digest.update(objectMapper.writeValueAsBytes(request));
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException | JsonProcessingException e) {
            throw new IllegalStateException("Could not hash request for idempotency check", e);
        }
    }

    /**
     * ON CONFLICT DO NOTHING handles two retries arriving at the same moment without an
     * exception. If another transaction has inserted the same key but not yet committed,
     * Postgres makes this insert wait. If that transaction commits, this inserts nothing and
     * returns false. If it rolls back, this insert goes ahead and returns true.
     *
     * created_at comes from the application Clock rather than the column's now() default, so
     * IdempotencyKeyCleanup measures the key's age against the same clock that stamped it.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean tryReserve(UUID userId, String key, String requestHash) {
        int inserted = jdbc.update("INSERT INTO idempotency_key (user_id, key, request_hash, created_at) "
                + "VALUES (?, ?, ?, ?) ON CONFLICT (user_id, key) DO NOTHING",
                userId, key, requestHash, Timestamp.from(clock.instant()));
        return inserted == 1;
    }

    /**
     * Returns the response saved by the request that first used this key. Under Postgres's
     * default READ COMMITTED isolation each statement sees the latest committed data, so this
     * sees a row that {@link #tryReserve} just waited for, even in the same transaction.
     *
     * @throws BusinessRuleViolationException (IDEMPOTENCY_KEY_REUSED) if the key was first used
     *     with a different request.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public <T> T replay(UUID userId, String key, String requestHash, Class<T> responseType) {
        List<StoredResponse> rows = jdbc.query(
                "SELECT request_hash, response_body::text AS response_body FROM idempotency_key "
                        + "WHERE user_id = ? AND key = ?",
                (rs, rowNum) -> new StoredResponse(rs.getString("request_hash"), rs.getString("response_body")),
                userId, key);
        if (rows.isEmpty() || rows.get(0).responseBody() == null) {
            // tryReserve and complete commit together, so a visible key always has a response.
            throw new IllegalStateException("Idempotency key " + key + " has no stored response");
        }
        StoredResponse stored = rows.get(0);
        if (!stored.requestHash().equals(requestHash)) {
            throw new BusinessRuleViolationException("IDEMPOTENCY_KEY_REUSED",
                    "This Idempotency-Key was already used with a different request.");
        }
        try {
            return objectMapper.readValue(stored.responseBody(), responseType);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not read stored idempotent response", e);
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void complete(UUID userId, String key, int responseStatus, Object responseBody) {
        try {
            jdbc.update("UPDATE idempotency_key SET response_status = ?, response_body = ?::jsonb "
                    + "WHERE user_id = ? AND key = ?", responseStatus, objectMapper.writeValueAsString(responseBody),
                    userId, key);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Could not store idempotent response", e);
        }
    }

    private record StoredResponse(String requestHash, String responseBody) {
    }
}
