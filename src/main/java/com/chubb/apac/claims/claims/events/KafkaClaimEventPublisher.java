package com.chubb.apac.claims.claims.events;

import com.chubb.apac.claims.reference.configuration.ClaimsProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Instant;
import java.util.UUID;

/**
 * Forwards domain events to Kafka only AFTER the DB transaction commits, so
 * consumers never see an event for a change that was rolled back.
 *
 * Known gap (accepted for this sprint): if the process dies between commit and
 * send, the event is lost. The fix is a transactional outbox table + relay.
 */
@Component
public class KafkaClaimEventPublisher {

    private static final Logger log = LoggerFactory.getLogger(KafkaClaimEventPublisher.class);

    /**
     * Wire format. Consumers depend on this JSON shape, not on our Java classes.
     * `region` lets a group-level consumer aggregate events from all regional clusters.
     */
    public record Envelope(UUID eventId, String eventType, String region, UUID claimId, String claimNumber,
                           Instant occurredAt, ClaimEvent payload) {
    }

    private final KafkaTemplate<String, String> kafka;
    private final ObjectMapper objectMapper;
    private final String topic;
    private final String region;

    public KafkaClaimEventPublisher(KafkaTemplate<String, String> kafka, ObjectMapper objectMapper,
                                    ClaimsProperties properties) {
        this.kafka = kafka;
        this.objectMapper = objectMapper;
        this.topic = properties.eventsTopic();
        this.region = properties.region();
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void publish(ClaimEvent event) {
        String json;
        try {
            json = objectMapper.writeValueAsString(new Envelope(event.eventId(), event.eventType(), region,
                    event.claimId(), event.claimNumber(), event.occurredAt(), event));
        } catch (JsonProcessingException e) {
            log.error("Could not serialise {} {}", event.eventType(), event.eventId(), e);
            return;
        }
        // Key = claimId so all events for one claim land on one partition, in order.
        kafka.send(topic, event.claimId().toString(), json).whenComplete((result, ex) -> {
            if (ex != null) {
                log.error("KAFKA PUBLISH FAILED event={} eventId={} claim={}", event.eventType(), event.eventId(),
                        event.claimNumber(), ex);
            } else {
                var meta = result.getRecordMetadata();
                log.info("KAFKA PUBLISHED event={} claim={} topic={} partition={} offset={}", event.eventType(),
                        event.claimNumber(), meta.topic(), meta.partition(), meta.offset());
            }
        });
    }
}
