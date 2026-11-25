package com.chubb.claims.claim.event;

import com.chubb.claims.claim.entity.Claim;
import com.chubb.claims.outbox.OutboxWriter;
import org.springframework.stereotype.Component;

/**
 * Thin claim-specific adapter over the generic OutboxWriter, so each transition service
 * appends its event in one line without repeating aggregate type / id / market plumbing.
 * Inherits OutboxWriter's MANDATORY propagation: callers must already be in the
 * transaction that changes the claim.
 */
@Component
public class ClaimEventRecorder {

    static final String AGGREGATE_TYPE = "Claim";

    private final OutboxWriter outboxWriter;

    public ClaimEventRecorder(OutboxWriter outboxWriter) {
        this.outboxWriter = outboxWriter;
    }

    public void record(Claim claim, ClaimEvent event) {
        outboxWriter.append(AGGREGATE_TYPE, claim.getId(), event.eventType(), claim.getMarket(), event);
    }
}
