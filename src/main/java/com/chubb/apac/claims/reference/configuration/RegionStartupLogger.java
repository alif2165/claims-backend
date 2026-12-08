package com.chubb.apac.claims.reference.configuration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Makes it obvious in the logs which region a deployment is serving. */
@Component
class RegionStartupLogger {

    private static final Logger log = LoggerFactory.getLogger(RegionStartupLogger.class);

    private final ClaimsProperties properties;

    RegionStartupLogger(ClaimsProperties properties) {
        this.properties = properties;
    }

    @EventListener(ApplicationReadyEvent.class)
    void logRegion() {
        log.info("CLAIMS REGION={} currency={} timezone={} topic={}", properties.region(), properties.currency(),
                properties.zoneId(), properties.eventsTopic());
    }
}
