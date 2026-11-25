package com.chubb.claims.claim.repository;

import com.chubb.claims.claim.entity.Handler;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface HandlerRepository extends JpaRepository<Handler, UUID> {

    Optional<Handler> findByPartyId(UUID partyId);
}
