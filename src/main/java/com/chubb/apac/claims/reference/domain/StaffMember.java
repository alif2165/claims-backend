package com.chubb.apac.claims.reference.domain;

import com.chubb.apac.claims.common.Role;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;

/** Seeded reference data: a handler or manager belonging to one team. */
@Entity
public class StaffMember {

    @Id
    private String id;
    private String name;
    @Enumerated(EnumType.STRING)
    private Role role;
    private String teamId;

    protected StaffMember() {
    }

    public String getId() { return id; }
    public String getName() { return name; }
    public Role getRole() { return role; }
    public String getTeamId() { return teamId; }
}
