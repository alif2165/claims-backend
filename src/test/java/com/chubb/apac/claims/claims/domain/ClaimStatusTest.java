package com.chubb.apac.claims.claims.domain;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Stream;

import static com.chubb.apac.claims.claims.domain.ClaimStatus.AWAITING_INFORMATION;
import static com.chubb.apac.claims.claims.domain.ClaimStatus.IN_REVIEW;
import static com.chubb.apac.claims.claims.domain.ClaimStatus.REJECTED;
import static com.chubb.apac.claims.claims.domain.ClaimStatus.SETTLED;
import static com.chubb.apac.claims.claims.domain.ClaimStatus.SUBMITTED;
import static com.chubb.apac.claims.claims.domain.ClaimStatus.WITHDRAWN;
import static org.assertj.core.api.Assertions.assertThat;

/** Exhaustive: every (from, to) pair is checked against the agreed lifecycle. */
class ClaimStatusTest {

    private static final Set<String> ALLOWED = Set.of(
            "SUBMITTED->IN_REVIEW",
            "IN_REVIEW->AWAITING_INFORMATION",
            "IN_REVIEW->SETTLED",
            "IN_REVIEW->REJECTED",
            "AWAITING_INFORMATION->IN_REVIEW",
            "AWAITING_INFORMATION->REJECTED",
            "SUBMITTED->WITHDRAWN",
            "IN_REVIEW->WITHDRAWN",
            "AWAITING_INFORMATION->WITHDRAWN");

    static Stream<Arguments> allPairs() {
        return Arrays.stream(ClaimStatus.values())
                .flatMap(from -> Arrays.stream(ClaimStatus.values()).map(to -> Arguments.of(from, to)));
    }

    @ParameterizedTest(name = "{0} -> {1}")
    @MethodSource("allPairs")
    void onlyAgreedTransitionsAreAllowed(ClaimStatus from, ClaimStatus to) {
        boolean expected = ALLOWED.contains(from + "->" + to);
        assertThat(from.canTransitionTo(to)).isEqualTo(expected);
    }

    @Test
    void settledRejectedAndWithdrawnAreTheOnlyTerminalStatuses() {
        assertThat(Arrays.stream(ClaimStatus.values()).filter(ClaimStatus::isTerminal))
                .containsExactlyInAnyOrder(SETTLED, REJECTED, WITHDRAWN);
        assertThat(ClaimStatus.openStatuses()).containsExactlyInAnyOrder(SUBMITTED, IN_REVIEW, AWAITING_INFORMATION);
    }
}
