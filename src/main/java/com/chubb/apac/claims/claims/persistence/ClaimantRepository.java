package com.chubb.apac.claims.claims.persistence;

import com.chubb.apac.claims.claims.domain.Claimant;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ClaimantRepository extends JpaRepository<Claimant, String> {
}
