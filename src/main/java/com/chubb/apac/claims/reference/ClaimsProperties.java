package com.chubb.apac.claims.reference;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.util.Map;

/**
 * Deployment configuration. The same build runs in every region; each deployment
 * sets CLAIMS_REGION (e.g. MY) and serves only that region, with its own
 * database and Kafka. The app refuses to start if the region is missing or unknown.
 *
 * @param region            the region this deployment serves (from CLAIMS_REGION)
 * @param regionCurrencies  catalogue of supported regions and their claim currency
 * @param eventsTopic       Kafka topic for claim events (one cluster per region)
 */
@Validated
@ConfigurationProperties(prefix = "claims")
public record ClaimsProperties(@NotBlank String region,
                               @NotEmpty Map<String, String> regionCurrencies,
                               @NotBlank String eventsTopic) {

    public ClaimsProperties {
        if (region == null || region.isBlank() || region.startsWith("${")) {
            throw new IllegalArgumentException("CLAIMS_REGION is not set. Set it to the region this deployment serves, "
                    + "one of " + (regionCurrencies == null ? "[]" : regionCurrencies.keySet()));
        }
        if (regionCurrencies != null && !regionCurrencies.containsKey(region)) {
            throw new IllegalArgumentException("Unknown region '" + region + "'. Set CLAIMS_REGION to one of "
                    + regionCurrencies.keySet());
        }
    }

    /** Claims in this deployment are in the region's local currency. */
    public String currency() {
        return regionCurrencies.get(region);
    }
}
