package com.chubb.apac.claims.notifications.listener;

import com.chubb.apac.claims.notifications.service.NotificationSender;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.Test;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/** Kafka is at-least-once: a redelivered event must not notify the claimant twice. */
class ClaimNotificationListenerTest {

    private final NotificationSender sender = mock(NotificationSender.class);
    private final ClaimNotificationListener listener = new ClaimNotificationListener(sender, new ObjectMapper());

    private static ConsumerRecord<String, String> record(String eventId, String eventType, long offset) {
        String json = """
                {"eventId": "%s", "eventType": "%s", "claimNumber": "CLM-SG-2026-000001",
                 "payload": {"claimantId": "cust-1", "amount": "4200.00", "currency": "SGD", "reason": "x"}}
                """.formatted(eventId, eventType);
        return new ConsumerRecord<>("claims.claim-events", 0, offset, "claim-1", json);
    }

    @Test
    void duplicateEventIsNotifiedOnce() {
        listener.onClaimEvent(record("e-1", "ClaimSettled", 10));
        listener.onClaimEvent(record("e-1", "ClaimSettled", 11)); // redelivery after a rebalance

        verify(sender, times(1)).send("cust-1", "CLM-SG-2026-000001",
                "Your claim CLM-SG-2026-000001 has been settled for 4200.00 SGD.");
    }

    @Test
    void distinctEventsAreEachNotified() {
        listener.onClaimEvent(record("e-1", "ClaimReported", 1));
        listener.onClaimEvent(record("e-2", "ClaimRejected", 2));

        verify(sender, times(2)).send(anyString(), anyString(), anyString());
    }

    @Test
    void internalEventsAreNotSentToTheClaimant() {
        listener.onClaimEvent(record("e-3", "ReserveChanged", 3));
        listener.onClaimEvent(record("e-4", "ClaimReassigned", 4));

        verify(sender, never()).send(anyString(), anyString(), anyString());
    }

    @Test
    void unreadableOrIdlessMessagesAreSkippedWithoutBlocking() {
        listener.onClaimEvent(new ConsumerRecord<>("claims.claim-events", 0, 5, "k", "{not json"));
        listener.onClaimEvent(new ConsumerRecord<>("claims.claim-events", 0, 6, "k", "{\"eventType\": \"ClaimSettled\"}"));
        listener.onClaimEvent(record("e-5", "ClaimReported", 7));

        verify(sender, times(1)).send(anyString(), anyString(), anyString());
    }
}
