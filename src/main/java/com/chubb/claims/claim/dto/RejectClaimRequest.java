package com.chubb.claims.claim.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * reasonCode is intentionally not @NotBlank here - the state machine's REJECT guard owns
 * that rule (422 REASON_REQUIRED). Combined "CODE: note" must fit the 500-char history column.
 */
public record RejectClaimRequest(
        @Size(max = 100) String reasonCode,
        @Size(max = 390) String note,
        @NotNull Long version
) {
}
