package com.chubb.apac.claims.claims.configuration;

import com.chubb.apac.claims.reference.configuration.ClaimsProperties;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

@Configuration
public class KafkaTopicConfig {

    /** 3 partitions keyed by claimId: per-claim ordering, parallel consumption across claims. */
    @Bean
    NewTopic claimEventsTopic(ClaimsProperties properties) {
        return TopicBuilder.name(properties.eventsTopic()).partitions(3).replicas(1).build();
    }
}
