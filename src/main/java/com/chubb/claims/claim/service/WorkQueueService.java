package com.chubb.claims.claim.service;

import com.chubb.claims.claim.entity.Claim;
import com.chubb.claims.claim.entity.Handler;
import com.chubb.claims.claim.enums.ClaimStatus;
import com.chubb.claims.claim.repository.ClaimRepository;
import com.chubb.claims.claim.repository.HandlerRepository;
import com.chubb.claims.common.auth.Actor;
import com.chubb.claims.common.auth.ActorContext;
import com.chubb.claims.common.auth.Role;
import com.chubb.claims.common.domain.Market;
import com.chubb.claims.common.domain.ProductType;
import com.chubb.claims.common.error.ForbiddenException;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class WorkQueueService {

    private final ClaimRepository claimRepository;
    private final HandlerRepository handlerRepository;

    public WorkQueueService(ClaimRepository claimRepository, HandlerRepository handlerRepository) {
        this.claimRepository = claimRepository;
        this.handlerRepository = handlerRepository;
    }

    public Page<Claim> search(ClaimStatus status, Market market, ProductType productType, String assigned,
                               int page, int size) {
        Actor actor = ActorContext.current();
        if (actor.role() == Role.CLAIMANT) {
            throw new ForbiddenException("Only claims officers can view the work queue.");
        }

        boolean unassignedOnly = "unassigned".equalsIgnoreCase(assigned);
        UUID handlerId = null;
        if ("me".equalsIgnoreCase(assigned)) {
            Handler handler = handlerRepository.findByPartyId(actor.userId())
                    .orElseThrow(() -> new IllegalStateException("No handler record for actor " + actor.userId()));
            handlerId = handler.getId();
        }

        Pageable pageable = PageRequest.of(page, size, Sort.by("slaDueAt").ascending());
        return claimRepository.findWorkQueue(status, market, productType, unassignedOnly, handlerId, pageable);
    }
}
