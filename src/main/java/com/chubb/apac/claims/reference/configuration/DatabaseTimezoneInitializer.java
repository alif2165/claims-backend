package com.chubb.apac.claims.reference.configuration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Makes the region's database DISPLAY timestamps in the region's local time
 * (e.g. +08 for SG/MY) for anyone querying it (Adminer, psql, BI tools).
 *
 * Storage is unchanged: columns are TIMESTAMPTZ, i.e. an absolute instant, so
 * 12:03+00 and 20:03+08 are the same value. Only the default session timezone of
 * the database changes. The API keeps returning ISO-8601 UTC (…Z).
 */
@Component
class DatabaseTimezoneInitializer {

    private static final Logger log = LoggerFactory.getLogger(DatabaseTimezoneInitializer.class);

    private final JdbcTemplate jdbc;
    private final ClaimsProperties properties;

    DatabaseTimezoneInitializer(JdbcTemplate jdbc, ClaimsProperties properties) {
        this.jdbc = jdbc;
        this.properties = properties;
    }

    @EventListener(ApplicationReadyEvent.class)
    void setDatabaseTimezone() {
        // zoneId() is validated against java.time, so it's a safe literal (e.g. Asia/Singapore).
        String zone = properties.zoneId().getId();
        try {
            String database = jdbc.queryForObject("SELECT quote_ident(current_database())", String.class);
            jdbc.execute("ALTER DATABASE " + database + " SET timezone TO '" + zone + "'");
            log.info("Database timezone set to {} (applies to new sessions; storage stays absolute)", zone);
        } catch (DataAccessException e) {
            // e.g. the app user isn't the database owner in a locked-down environment
            log.warn("Could not set database timezone to {}: {}", zone, e.getMessage());
        }
    }
}
