package com.chubb.apac.claims.reference.configuration;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.Map;

/**
 * Deployment configuration. The same build runs in every region; each deployment
 * sets CLAIMS_REGION (e.g. MY) and serves only that region, with its own
 * database and Kafka. The app refuses to start if the region is missing or unknown.
 *
 * @param region      the region this deployment serves (from CLAIMS_REGION)
 * @param regions     catalogue of supported regions: claim currency and local timezone
 * @param eventsTopic Kafka topic for claim events (one cluster per region)
 */
@Validated
@ConfigurationProperties(prefix = "claims")
public record ClaimsProperties(@NotBlank String region,
                               @NotEmpty Map<String, Region> regions,
                               @NotBlank String eventsTopic) {

    /** Per-region settings. */
    public record Region(@NotBlank String currency, @NotBlank String timezone) {
    }

    public ClaimsProperties {
        var known = regions == null ? "[]" : regions.keySet().toString();
        if (region == null || region.isBlank() || region.startsWith("${")) {
            throw new IllegalArgumentException(
                    "CLAIMS_REGION is not set. Set it to the region this deployment serves, one of " + known);
        }
        if (regions != null && !regions.containsKey(region)) {
            throw new IllegalArgumentException("Unknown region '" + region + "'. Set CLAIMS_REGION to one of " + known);
        }
        if (regions != null) {
            regions.forEach((code, r) -> {
                try {
                    ZoneId.of(r.timezone());
                } catch (DateTimeException | NullPointerException e) {
                    throw new IllegalArgumentException("Region " + code + " has an invalid timezone: " + r.timezone());
                }
            });
        }
    }

    /** Claims in this deployment are in the region's local currency. */
    public String currency() {
        return regions.get(region).currency();
    }

    /** The region's local timezone, used to display timestamps in its database. */
    public ZoneId zoneId() {
        return ZoneId.of(regions.get(region).timezone());
    }
}
