package com.chubb.apac.claims.reference.repository;

import com.chubb.apac.claims.common.LineOfBusiness;
import com.chubb.apac.claims.reference.domain.Team;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface TeamRepository extends JpaRepository<Team, String> {

    Optional<Team> findByMarketAndLineOfBusiness(String market, LineOfBusiness lineOfBusiness);
}
