package com.chubb.apac.claims.notifications.service;

/** Delivery channel for claimant messages (email/SMS/push in a real system). */
public interface NotificationSender {

    void send(String claimantId, String claimNumber, String message);
}
