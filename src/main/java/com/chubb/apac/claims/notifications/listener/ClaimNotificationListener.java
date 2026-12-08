package com.chubb.apac.claims.notifications.listener;

import com.chubb.apac.claims.notifications.service.NotificationSender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tells claimants about things they need to know or act on. Reads the JSON
 * envelope rather than importing the claims module's Java classes, so this
 * module could be lifted into its own service unchanged.
 *
 * Kafka delivers at-least-once, so events are de-duplicated by eventId.
 * The seen-set is in memory (lost on restart); a real service would store it.
 */
@Component
public class ClaimNotificationListener {

    private static final Logger log = LoggerFactory.getLogger(ClaimNotificationListener.class);

    private final NotificationSender sender;
    private final ObjectMapper objectMapper;
    private final Set<String> processedEventIds = ConcurrentHashMap.newKeySet();

    public ClaimNotificationListener(NotificationSender sender, ObjectMapper objectMapper) {
        this.sender = sender;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(topics = "${claims.events-topic}", groupId = "notifications")
    public void onClaimEvent(ConsumerRecord<String, String> record) {
        JsonNode envelope;
        try {
            envelope = objectMapper.readTree(record.value());
        } catch (IOException | IllegalArgumentException e) {
            // A poison message would otherwise be retried forever and block the partition.
            log.warn("KAFKA SKIPPED unreadable message partition={} offset={}", record.partition(), record.offset());
            return;
        }
        if (envelope == null || envelope.path("eventId").asText().isEmpty()) {
            log.warn("KAFKA SKIPPED message without eventId partition={} offset={}", record.partition(),
                    record.offset());
            return;
        }
        log.info("KAFKA CONSUMED event={} claim={} partition={} offset={}", envelope.path("eventType").asText(),
                envelope.path("claimNumber").asText(), record.partition(), record.offset());
        if (!processedEventIds.add(envelope.path("eventId").asText())) {
            log.info("KAFKA DUPLICATE skipped eventId={}", envelope.path("eventId").asText());
            return;
        }
        JsonNode payload = envelope.path("payload");
        String claimNumber = envelope.path("claimNumber").asText();
        String text = switch (envelope.path("eventType").asText()) {
            case "ClaimReported" -> "We have received your claim " + claimNumber + ".";
            case "InformationRequested" -> "We need more information on claim " + claimNumber + ": "
                    + payload.path("question").asText();
            case "ClaimSettled" -> "Your claim " + claimNumber + " has been settled for "
                    + payload.path("amount").asText() + " " + payload.path("currency").asText() + ".";
            case "ClaimRejected" -> "Your claim " + claimNumber + " was not approved. Reason: "
                    + payload.path("reason").asText();
            case "ClaimWithdrawn" -> "Your claim " + claimNumber + " has been withdrawn as you requested.";
            default -> null; // internal events (assignment, reserve changes) are not claimant-facing
        };
        if (text != null) {
            sender.send(payload.path("claimantId").asText(), claimNumber, text);
        }
    }
}
