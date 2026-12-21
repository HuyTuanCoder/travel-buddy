package com.travelbuddy.analyticsservice;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.io.ClassPathResource;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Verifies the service boots cleanly, exposes only status on {@code /actuator/health}, and
 * packages the shared event schemas on the classpath.
 */
@SpringBootTest
@AutoConfigureMockMvc
class AnalyticsServiceApplicationTests {

  @Autowired
  private MockMvc mockMvc;

  @Test
  void contextLoads() {
    assertThat(new ClassPathResource("shared-events/envelope.v1.json").exists()).isTrue();
    assertThat(new ClassPathResource("shared-events/schemas/TripCreated.v1.json").exists()).isTrue();
  }

  @Test
  void healthEndpointReportsStatusWithoutDetails() throws Exception {
    mockMvc.perform(get("/actuator/health"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.status").value("UP"))
        .andExpect(jsonPath("$.components").doesNotExist());
  }
}
