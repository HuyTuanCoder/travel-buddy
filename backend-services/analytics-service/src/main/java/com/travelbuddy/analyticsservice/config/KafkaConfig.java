package com.travelbuddy.analyticsservice.config;

import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.apache.kafka.common.serialization.StringSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.serializer.ErrorHandlingDeserializer;
import org.springframework.util.backoff.BackOff;
import org.springframework.util.backoff.ExponentialBackOff;

import java.util.HashMap;
import java.util.Map;

/**
 * Kafka topic declarations, producer/consumer factories, and outage-vs-poison error handling for
 * {@code analytics-service}.
 *
 * <p>Key invariants:
 * <ul>
 *   <li>Topics are declared explicitly (never auto-created) with 6 partitions and 30-day retention.</li>
 *   <li>Producer uses {@code acks=all} and {@code enable.idempotence=true} for {@code ui.events}
 *       and dead-letter publishing.</li>
 *   <li>Consumer uses {@code auto.offset.reset=earliest}, {@code enable.auto.commit=false},
 *       {@code MANUAL_IMMEDIATE} acks, and optional static membership ({@code group.instance.id}).</li>
 *   <li>Transient database outages retry in place with capped exponential backoff instead of
 *       dead-lettering valid events; poison failures retry 3 times then route to
 *       {@value #DLT_TOPIC}.</li>
 * </ul>
 */
@Configuration
@EnableConfigurationProperties(AnalyticsProperties.class)
public class KafkaConfig {

  private static final Logger log = LoggerFactory.getLogger(KafkaConfig.class);

  private final AnalyticsProperties properties;

  @Value("${spring.kafka.bootstrap-servers:localhost:9092}")
  private String bootstrapServers;

  @Value("${spring.kafka.consumer.group-id:analytics-service}")
  private String groupId;

  @Value("${analytics.kafka.instance-id:}")
  private String groupInstanceId;

  @Value("${analytics.kafka.replication-factor:1}")
  private int replicationFactor;

  @Value("${analytics.kafka.enabled:false}")
  private boolean kafkaEnabled;

  public KafkaConfig(AnalyticsProperties properties) {
    this.properties = properties;
  }

  @Bean
  public NewTopic tripEventsTopic() {
    return domainTopic(AnalyticsConstants.TRIP_EVENTS_TOPIC);
  }

  @Bean
  public NewTopic expenseEventsTopic() {
    return domainTopic(AnalyticsConstants.EXPENSE_EVENTS_TOPIC);
  }

  @Bean
  public NewTopic accountEventsTopic() {
    return domainTopic(AnalyticsConstants.ACCOUNT_EVENTS_TOPIC);
  }

  @Bean
  public NewTopic uiEventsTopic() {
    return domainTopic(AnalyticsConstants.UI_EVENTS_TOPIC);
  }

  @Bean
  public NewTopic dltTopic() {
    return domainTopic(AnalyticsConstants.DLT_TOPIC);
  }

  private NewTopic domainTopic(String name) {
    return TopicBuilder.name(name)
        .partitions(properties.getKafkaPartitions())
        .replicas(replicationFactor)
        .config("retention.ms", properties.getKafkaRetentionMs())
        .build();
  }

  @Bean
  public ProducerFactory<String, String> analyticsProducerFactory() {
    Map<String, Object> props = new HashMap<>();
    props.put(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
    props.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
    props.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
    // Durable, duplicate-safe producer settings matching messaging plan 3.3 / 3.4.
    props.put(ProducerConfig.ACKS_CONFIG, "all");
    props.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, true);
    props.put(ProducerConfig.RETRIES_CONFIG, properties.getProducerRetries());
    props.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, properties.getDeliveryTimeoutMs());
    props.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, properties.getRequestTimeoutMs());
    return new DefaultKafkaProducerFactory<>(props);
  }

  @Bean
  public KafkaTemplate<String, String> analyticsKafkaTemplate(
      ProducerFactory<String, String> analyticsProducerFactory) {
    return new KafkaTemplate<>(analyticsProducerFactory);
  }

  @Bean
  public ConsumerFactory<String, String> analyticsConsumerFactory() {
    Map<String, Object> props = new HashMap<>();
    props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
    props.put(ConsumerConfig.GROUP_ID_CONFIG, groupId);
    // New business consumers start from earliest offset and commit manually strictly after DB commit.
    props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
    props.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
    // ErrorHandlingDeserializer stops malformed bytes from causing an infinite poll crash loop.
    props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, ErrorHandlingDeserializer.class);
    props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, ErrorHandlingDeserializer.class);
    props.put(ErrorHandlingDeserializer.KEY_DESERIALIZER_CLASS, StringDeserializer.class);
    props.put(ErrorHandlingDeserializer.VALUE_DESERIALIZER_CLASS, StringDeserializer.class);
    if (groupInstanceId != null && !groupInstanceId.isBlank()) {
      // Static membership (KIP-345): rolling restarts keep partition assignments without rebalancing.
      props.put(ConsumerConfig.GROUP_INSTANCE_ID_CONFIG, groupInstanceId);
    }
    return new DefaultKafkaConsumerFactory<>(props);
  }

  @Bean
  public DefaultErrorHandler analyticsErrorHandler(KafkaTemplate<String, String> analyticsKafkaTemplate) {
    DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(
        analyticsKafkaTemplate,
        (record, ex) -> {
          log.error(
              "Routing poison event to DLT topic={} partition={} offset={} key={} error={}",
              record.topic(), record.partition(), record.offset(), record.key(), ex.getMessage());
          return new TopicPartition(
              AnalyticsConstants.DLT_TOPIC,
              record.partition() % properties.getKafkaPartitions());
        });

    ExponentialBackOff poisonBackOff = new ExponentialBackOff(
        properties.getPoisonBackOffInitialMs(), properties.getPoisonBackOffMultiplier());
    poisonBackOff.setMaxAttempts(properties.getPoisonMaxAttempts());

    DefaultErrorHandler handler = new DefaultErrorHandler(recoverer, poisonBackOff);
    // Outage vs poison: when Postgres/TimescaleDB is down, retry in place with capped backoff
    // rather than dead-lettering healthy events (messaging field guide 9.5).
    handler.setBackOffFunction((record, ex) -> isDatabaseOutage(ex) ? outageBackOff() : poisonBackOff);
    return handler;
  }

  @Bean
  public ConcurrentKafkaListenerContainerFactory<String, String> kafkaListenerContainerFactory(
      ConsumerFactory<String, String> analyticsConsumerFactory,
      DefaultErrorHandler analyticsErrorHandler) {
    ConcurrentKafkaListenerContainerFactory<String, String> factory =
        new ConcurrentKafkaListenerContainerFactory<>();
    factory.setConsumerFactory(analyticsConsumerFactory);
    factory.setCommonErrorHandler(analyticsErrorHandler);
    // Disabled by default until Kafka (--profile messaging) is running.
    factory.setAutoStartup(kafkaEnabled);
    ContainerProperties props = factory.getContainerProperties();
    // Ack strictly after the transactional DB write finishes inside AnalyticsKafkaListener.
    props.setAckMode(ContainerProperties.AckMode.MANUAL_IMMEDIATE);
    props.setShutdownTimeout(properties.getListenerShutdownTimeoutMs());
    return factory;
  }

  static boolean isDatabaseOutage(Throwable ex) {
    Throwable cursor = ex;
    while (cursor != null) {
      if (cursor instanceof TransientDataAccessException
          || cursor instanceof DataAccessResourceFailureException
          || cursor instanceof CannotGetJdbcConnectionException) {
        return true;
      }
      cursor = cursor.getCause();
    }
    return false;
  }

  private BackOff outageBackOff() {
    ExponentialBackOff backOff = new ExponentialBackOff(
        properties.getOutageBackOffInitialMs(), properties.getOutageBackOffMultiplier());
    backOff.setMaxInterval(properties.getOutageMaxIntervalMs());
    return backOff;
  }
}
