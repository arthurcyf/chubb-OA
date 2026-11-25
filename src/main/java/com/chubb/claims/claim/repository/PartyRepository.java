package com.chubb.claims.claim.repository;

import com.chubb.claims.claim.entity.Party;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PartyRepository extends JpaRepository<Party, UUID> {
}
