package com.chubb.apac.claims.claims.domain;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Claims lifecycle. The allowed transitions live in ONE table so the rules are
 * readable in one place and can be tested exhaustively.
 *
 * SUBMITTED -> IN_REVIEW                (handler picks up)
 * IN_REVIEW -> AWAITING_INFORMATION     (handler asks claimant for more info)
 * AWAITING_INFORMATION -> IN_REVIEW     (claimant responds)
 * AWAITING_INFORMATION -> REJECTED      (handler declines without waiting, e.g. no response)
 * IN_REVIEW -> SETTLED | REJECTED       (handler decision; terminal)
 * any open status -> WITHDRAWN          (claimant withdraws; terminal)
 */
public enum ClaimStatus {
    SUBMITTED,
    IN_REVIEW,
    AWAITING_INFORMATION,
    SETTLED,
    REJECTED,
    WITHDRAWN;

    private static final Map<ClaimStatus, Set<ClaimStatus>> ALLOWED = new EnumMap<>(ClaimStatus.class);

    static {
        ALLOWED.put(SUBMITTED, EnumSet.of(IN_REVIEW, WITHDRAWN));
        ALLOWED.put(IN_REVIEW, EnumSet.of(AWAITING_INFORMATION, SETTLED, REJECTED, WITHDRAWN));
        ALLOWED.put(AWAITING_INFORMATION, EnumSet.of(IN_REVIEW, REJECTED, WITHDRAWN));
        ALLOWED.put(SETTLED, EnumSet.noneOf(ClaimStatus.class));
        ALLOWED.put(REJECTED, EnumSet.noneOf(ClaimStatus.class));
        ALLOWED.put(WITHDRAWN, EnumSet.noneOf(ClaimStatus.class));
    }

    public boolean canTransitionTo(ClaimStatus target) {
        return ALLOWED.get(this).contains(target);
    }

    public boolean isTerminal() {
        return ALLOWED.get(this).isEmpty();
    }

    /** Open claims count towards workload and outstanding liability exposure. */
    public static Set<ClaimStatus> openStatuses() {
        return EnumSet.of(SUBMITTED, IN_REVIEW, AWAITING_INFORMATION);
    }
}
