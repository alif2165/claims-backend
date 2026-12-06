package com.chubb.apac.claims.reference;

import com.chubb.apac.claims.common.Actor;
import com.chubb.apac.claims.common.Role;
import com.chubb.apac.claims.common.error.ForbiddenException;
import org.springframework.stereotype.Service;

/**
 * Resolves the calling staff member and checks they may use THIS deployment:
 * right role, known staff id, and a team in this deployment's region.
 */
@Service
public class StaffDirectory {

    private final StaffMemberRepository staff;
    private final TeamRepository teams;
    private final ClaimsProperties properties;

    public StaffDirectory(StaffMemberRepository staff, TeamRepository teams, ClaimsProperties properties) {
        this.staff = staff;
        this.teams = teams;
        this.properties = properties;
    }

    public StaffMember require(Actor actor, Role role) {
        actor.requireRole(role);
        StaffMember member = staff.findById(actor.id())
                .filter(s -> s.getRole() == role)
                .orElseThrow(() -> new ForbiddenException("Unknown " + role.name().toLowerCase() + " " + actor.id()));
        String staffRegion = teams.findById(member.getTeamId()).map(Team::getMarket).orElse("?");
        if (!staffRegion.equals(properties.region())) {
            throw new ForbiddenException(actor.id() + " belongs to region " + staffRegion
                    + "; this deployment serves " + properties.region());
        }
        return member;
    }
}
