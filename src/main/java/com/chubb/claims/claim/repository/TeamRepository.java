package com.chubb.claims.claim.repository;

import com.chubb.claims.claim.entity.Team;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TeamRepository extends JpaRepository<Team, UUID> {
}
