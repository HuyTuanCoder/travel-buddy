package com.travelbuddy.itineraryservice.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.util.HashMap;
import java.util.Map;

/**
 * Kafka topic and idempotent producer configuration for the transactional outbox relay.
 * Disabled unless {@code itinerary.outbox.enabled=true} so unit tests and local runs without
 * {@code --profile messaging} never attempt broker connections.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "itinerary.outbox.enabled", havingValue = "true")
public class KafkaProducerConfig {

  public static final String TRIP_EVENTS_TOPIC = "trip.events";
  private static final int DEFAULT_PARTITIONS = 6;
  private static final String RETENTION_30_DAYS_MS = "2592000000";

  @Value("${spring.kafka.bootstrap-servers:kafka:9092}")
  private String bootstrapServers;

  @Value("${itinerary.kafka.replication-factor:1}")
  private int replicationFactor;

  @Bean
  public NewTopic tripEventsTopic() {
    return TopicBuilder.name(TRIP_EVENTS_TOPIC)
        .partitions(DEFAULT_PARTITIONS)
        .replicas(replicationFactor)
        .config("retention.ms", RETENTION_30_DAYS_MS)
        .build();
  }

  @Bean
  public ProducerFactory<String, String> outboxProducerFactory() {
    Map<String, Object> props = new HashMap<>();
    props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
    props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
    props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
    // acks=all + idempotence guarantees durable, duplicate-safe publishes across producer retries.
    props.put(ProducerConfig.ACKS_CONFIG, "all");
    props.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);
    props.put(ProducerConfig.RETRIES_CONFIG, 3);
    props.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, 15_000);
    props.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, 5_000);
    return new DefaultKafkaProducerFactory<>(props);
  }

  @Bean
  public KafkaTemplate<String, String> outboxKafkaTemplate(ProducerFactory<String, String> outboxProducerFactory) {
    return new KafkaTemplate<>(outboxProducerFactory);
  }
}
