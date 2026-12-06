package com.chubb.apac.claims.reference;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.util.Set;

/** Externalised configuration: supported markets and the Kafka topic name. */
@Validated
@ConfigurationProperties(prefix = "claims")
public record ClaimsProperties(@NotEmpty Set<String> markets, @NotBlank String eventsTopic) {

    public boolean supportsMarket(String market) {
        return market != null && markets.contains(market);
    }
}
