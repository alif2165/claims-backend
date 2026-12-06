package com.chubb.apac.claims.claims.api;

import com.chubb.apac.claims.common.LineOfBusiness;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Pattern;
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

    public record ReportClaim(@NotBlank @Size(max = 50) String policyNumber,
                              @NotBlank String market,
                              @NotNull LineOfBusiness lineOfBusiness,
                              @NotNull @PastOrPresent LocalDate incidentDate,
                              @NotBlank @Size(max = 5000) String incidentDescription,
                              Map<String, Object> incidentDetails,
                              @NotBlank @Pattern(regexp = "[A-Z]{3}", message = "must be an ISO 4217 code")
                              String currency,
                              @NotNull @Valid ClaimantContact claimant) {
    }

    public record RequestInformation(@NotBlank @Size(max = 2000) String question) {
    }

    public record ProvideInformation(@NotBlank @Size(max = 5000) String response) {
    }

    public record SetReserve(@NotNull @DecimalMin("0.00") BigDecimal amount, @Size(max = 500) String reason) {
    }

    public record Settle(@NotNull @DecimalMin(value = "0.00", inclusive = false) BigDecimal amount,
                         @Size(max = 2000) String note) {
    }

    public record Reject(@NotBlank @Size(max = 2000) String reason) {
    }
}
