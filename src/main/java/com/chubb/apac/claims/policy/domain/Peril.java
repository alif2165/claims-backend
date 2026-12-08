package com.chubb.apac.claims.policy.domain;

import com.chubb.apac.claims.common.LineOfBusiness;

import java.util.EnumSet;
import java.util.Set;

/** Cause of loss. Each peril only makes sense for some lines of business (no FLOOD on a car policy). */
public enum Peril {
    FIRE(LineOfBusiness.PROPERTY),
    FLOOD(LineOfBusiness.PROPERTY),
    THEFT(LineOfBusiness.MOTOR, LineOfBusiness.PROPERTY),
    ACCIDENTAL_DAMAGE(LineOfBusiness.MOTOR, LineOfBusiness.PROPERTY),
    THIRD_PARTY(LineOfBusiness.MOTOR);

    private final Set<LineOfBusiness> linesOfBusiness;

    Peril(LineOfBusiness first, LineOfBusiness... rest) {
        this.linesOfBusiness = EnumSet.of(first, rest);
    }

    public boolean appliesTo(LineOfBusiness lineOfBusiness) {
        return linesOfBusiness.contains(lineOfBusiness);
    }
}
