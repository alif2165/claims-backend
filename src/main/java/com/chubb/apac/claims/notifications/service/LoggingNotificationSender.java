package com.chubb.apac.claims.notifications.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Stand-in channel: logs the message. Swap for an email/SMS adapter without touching the listener. */
@Component
public class LoggingNotificationSender implements NotificationSender {

    private static final Logger log = LoggerFactory.getLogger(LoggingNotificationSender.class);

    @Override
    public void send(String claimantId, String claimNumber, String message) {
        log.info("NOTIFY claimant={} claim={} message=\"{}\"", claimantId, claimNumber, message);
    }
}
