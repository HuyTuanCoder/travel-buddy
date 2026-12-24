package com.travelbuddy.analyticsservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Externalized tuning knobs for {@code analytics-service} under prefix {@code analytics.*}.
 * Default values match the original hard-coded baseline so zero runtime configuration changes are
 * required in existing environments.
 */
@ConfigurationProperties(prefix = "analytics")
public class AnalyticsProperties {

  private int kafkaPartitions = 6;
  private String kafkaRetentionMs = "2592000000";
  private int producerRetries = 3;
  private int deliveryTimeoutMs = 15_000;
  private int requestTimeoutMs = 5_000;
  private long ackTimeoutSeconds = 5L;
  private long poisonBackOffInitialMs = 500L;
  private double poisonBackOffMultiplier = 2.0;
  private long poisonMaxAttempts = 3L;
  private long outageBackOffInitialMs = 1_000L;
  private double outageBackOffMultiplier = 2.0;
  private long outageMaxIntervalMs = 30_000L;
  private long listenerShutdownTimeoutMs = 30_000L;
  private int rateLimitMaxEvents = 100;
  private long rateLimitWindowSeconds = 60L;
  private int rebuildPageSize = 500;

  public int getKafkaPartitions() {
    return kafkaPartitions;
  }

  public void setKafkaPartitions(int kafkaPartitions) {
    this.kafkaPartitions = kafkaPartitions;
  }

  public String getKafkaRetentionMs() {
    return kafkaRetentionMs;
  }

  public void setKafkaRetentionMs(String kafkaRetentionMs) {
    this.kafkaRetentionMs = kafkaRetentionMs;
  }

  public int getProducerRetries() {
    return producerRetries;
  }

  public void setProducerRetries(int producerRetries) {
    this.producerRetries = producerRetries;
  }

  public int getDeliveryTimeoutMs() {
    return deliveryTimeoutMs;
  }

  public void setDeliveryTimeoutMs(int deliveryTimeoutMs) {
    this.deliveryTimeoutMs = deliveryTimeoutMs;
  }

  public int getRequestTimeoutMs() {
    return requestTimeoutMs;
  }

  public void setRequestTimeoutMs(int requestTimeoutMs) {
    this.requestTimeoutMs = requestTimeoutMs;
  }

  public long getAckTimeoutSeconds() {
    return ackTimeoutSeconds;
  }

  public void setAckTimeoutSeconds(long ackTimeoutSeconds) {
    this.ackTimeoutSeconds = ackTimeoutSeconds;
  }

  public long getPoisonBackOffInitialMs() {
    return poisonBackOffInitialMs;
  }

  public void setPoisonBackOffInitialMs(long poisonBackOffInitialMs) {
    this.poisonBackOffInitialMs = poisonBackOffInitialMs;
  }

  public double getPoisonBackOffMultiplier() {
    return poisonBackOffMultiplier;
  }

  public void setPoisonBackOffMultiplier(double poisonBackOffMultiplier) {
    this.poisonBackOffMultiplier = poisonBackOffMultiplier;
  }

  public long getPoisonMaxAttempts() {
    return poisonMaxAttempts;
  }

  public void setPoisonMaxAttempts(long poisonMaxAttempts) {
    this.poisonMaxAttempts = poisonMaxAttempts;
  }

  public long getOutageBackOffInitialMs() {
    return outageBackOffInitialMs;
  }

  public void setOutageBackOffInitialMs(long outageBackOffInitialMs) {
    this.outageBackOffInitialMs = outageBackOffInitialMs;
  }

  public double getOutageBackOffMultiplier() {
    return outageBackOffMultiplier;
  }

  public void setOutageBackOffMultiplier(double outageBackOffMultiplier) {
    this.outageBackOffMultiplier = outageBackOffMultiplier;
  }

  public long getOutageMaxIntervalMs() {
    return outageMaxIntervalMs;
  }

  public void setOutageMaxIntervalMs(long outageMaxIntervalMs) {
    this.outageMaxIntervalMs = outageMaxIntervalMs;
  }

  public long getListenerShutdownTimeoutMs() {
    return listenerShutdownTimeoutMs;
  }

  public void setListenerShutdownTimeoutMs(long listenerShutdownTimeoutMs) {
    this.listenerShutdownTimeoutMs = listenerShutdownTimeoutMs;
  }

  public int getRateLimitMaxEvents() {
    return rateLimitMaxEvents;
  }

  public void setRateLimitMaxEvents(int rateLimitMaxEvents) {
    this.rateLimitMaxEvents = rateLimitMaxEvents;
  }

  public long getRateLimitWindowSeconds() {
    return rateLimitWindowSeconds;
  }

  public void setRateLimitWindowSeconds(long rateLimitWindowSeconds) {
    this.rateLimitWindowSeconds = rateLimitWindowSeconds;
  }

  public int getRebuildPageSize() {
    return rebuildPageSize;
  }

  public void setRebuildPageSize(int rebuildPageSize) {
    this.rebuildPageSize = rebuildPageSize;
  }
}
