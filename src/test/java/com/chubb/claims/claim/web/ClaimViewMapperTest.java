package com.chubb.claims.claim.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.chubb.claims.claim.dto.ClaimDetailResponse;
import com.chubb.claims.claim.entity.Claim;
import com.chubb.claims.claim.entity.ClaimNote;
import com.chubb.claims.claim.entity.ReserveEntry;
import com.chubb.claims.claim.enums.ClaimStatus;
import com.chubb.claims.claim.enums.ReserveType;
import com.chubb.claims.common.auth.Role;
import com.chubb.claims.common.domain.Market;
import com.chubb.claims.common.domain.ProductType;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ClaimViewMapperTest {

    private final Claim claim = new Claim("SG-MTR-2026-000001", UUID.randomUUID(), UUID.randomUUID(),
            Market.SG, ProductType.MOTOR, new BigDecimal("50000.00"), new BigDecimal("500.00"), "SGD",
            ClaimStatus.UNDER_ASSESSMENT, LocalDate.of(2026, 11, 1), Instant.now(), "desc", "loc",
            UUID.randomUUID(), Instant.now());

    private final List<ReserveEntry> reserves = List.of(
            new ReserveEntry(claim.getId(), ReserveType.INDEMNITY, new BigDecimal("10000.00"), "SGD",
                    UUID.randomUUID(), "assessment", Instant.now()));

    private final List<ClaimNote> notes = List.of(
            new ClaimNote(claim.getId(), UUID.randomUUID(), "internal note", true, Instant.now()),
            new ClaimNote(claim.getId(), UUID.randomUUID(), "visible note", false, Instant.now()));

    @Test
    void claimantViewHidesReservesEntirely() {
        ClaimDetailResponse view = ClaimViewMapper.toDetail(claim, reserves, notes, Role.CLAIMANT);

        assertThat(view.reserves()).isNull();
    }

    @Test
    void claimantViewHidesInternalNotes() {
        ClaimDetailResponse view = ClaimViewMapper.toDetail(claim, reserves, notes, Role.CLAIMANT);

        assertThat(view.notes()).hasSize(1);
        assertThat(view.notes().get(0).body()).isEqualTo("visible note");
        assertThat(view.notes()).noneMatch(n -> n.internal());
    }

    @Test
    void officerViewIncludesReservesAndAllNotes() {
        ClaimDetailResponse handlerView = ClaimViewMapper.toDetail(claim, reserves, notes, Role.HANDLER);
        ClaimDetailResponse managerView = ClaimViewMapper.toDetail(claim, reserves, notes, Role.MANAGER);

        assertThat(handlerView.reserves()).hasSize(1);
        assertThat(handlerView.notes()).hasSize(2);
        assertThat(managerView.reserves()).hasSize(1);
        assertThat(managerView.notes()).hasSize(2);
    }
}
