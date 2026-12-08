package com.chubb.apac.claims.claims.dto;

import com.chubb.apac.claims.claims.domain.RejectionReason;
import com.chubb.apac.claims.common.LineOfBusiness;
import com.chubb.apac.claims.policy.domain.Peril;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;

/** Request bodies. Shape validation here (400); business rules live in the aggregate (409/422). */
public final class ClaimRequests {

    private ClaimRequests() {
    }

    public record ClaimantContact(@NotBlank @Size(max = 200) String name,
                                  @Email @Size(max = 200) String email,
                                  @Size(max = 50) String phone) {
    }

    /**
     * No market or currency: the deployment's region (CLAIMS_REGION) decides both,
     * so a claimant can't file into another region's deployment by mistake. No policy number
     * needed: the backend finds the claimant's policy from the line of business, peril and
     * incident date. policyNumber is optional, only to choose when several policies cover it.
     */
    public record ReportClaim(@NotNull LineOfBusiness lineOfBusiness,
                              @NotNull Peril peril,
                              @NotNull @PastOrPresent LocalDate incidentDate,
                              @NotBlank @Size(max = 5000) String incidentDescription,
                              Map<String, Object> incidentDetails,
                              @NotNull @Valid ClaimantContact claimant,
                              @Size(max = 50) String policyNumber) {
    }

    public record RequestInformation(@NotBlank @Size(max = 2000) String question) {
    }

    /** handlerId: a handler in the claim's team. */
    public record Reassign(@NotBlank @Size(max = 50) String handlerId, @Size(max = 500) String reason) {
    }

    public record Withdraw(@Size(max = 2000) String reason) {
    }

    public record ProvideInformation(@NotBlank @Size(max = 5000) String response) {
    }

    public record SetReserve(@NotNull @DecimalMin("0.00") BigDecimal amount, @Size(max = 500) String reason) {
    }

    /** The handler's assessed loss; the payout is worked out from the policy's excess and limit. */
    public record Settle(@NotNull @DecimalMin(value = "0.00", inclusive = false) BigDecimal assessedLoss,
                         @Size(max = 2000) String note) {
    }

    /** reason is required for OTHER; otherwise it is optional and the code's standard wording is used. */
    public record Reject(@NotNull RejectionReason reasonCode, @Size(max = 2000) String reason) {
    }
}
