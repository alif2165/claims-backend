package com.chubb.apac.claims.reference.repository;

import com.chubb.apac.claims.reference.domain.StaffMember;
import org.springframework.data.jpa.repository.JpaRepository;

public interface StaffMemberRepository extends JpaRepository<StaffMember, String> {
}
