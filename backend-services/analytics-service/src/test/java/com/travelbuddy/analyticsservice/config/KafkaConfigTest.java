package com.travelbuddy.analyticsservice.config;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.CannotGetJdbcConnectionException;

import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies outage-vs-poison error classification inside {@link KafkaConfig}.
 */
class KafkaConfigTest {

  @Test
  void classifiesDatabaseOutagesAsTransientNotPoison() {
    assertThat(KafkaConfig.isDatabaseOutage(new CannotGetJdbcConnectionException("db down"))).isTrue();
    assertThat(KafkaConfig.isDatabaseOutage(new DataAccessResourceFailureException("lost socket"))).isTrue();
    assertThat(KafkaConfig.isDatabaseOutage(new QueryTimeoutException("timeout"))).isTrue();
    assertThat(KafkaConfig.isDatabaseOutage(new RuntimeException("wrap", new CannotGetJdbcConnectionException("nested")))).isTrue();
  }

  @Test
  void classifiesLogicAndSerializationBugsAsPoison() {
    assertThat(KafkaConfig.isDatabaseOutage(new NullPointerException("bug"))).isFalse();
    assertThat(KafkaConfig.isDatabaseOutage(new IllegalArgumentException("bad event"))).isFalse();
    assertThat(KafkaConfig.isDatabaseOutage(new SQLException("syntax error"))).isFalse();
  }
}
