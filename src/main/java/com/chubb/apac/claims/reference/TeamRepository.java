package com.chubb.apac.claims.reference;

import com.chubb.apac.claims.common.LineOfBusiness;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface TeamRepository extends JpaRepository<Team, String> {

    Optional<Team> findByMarketAndLineOfBusiness(String market, LineOfBusiness lineOfBusiness);
}
