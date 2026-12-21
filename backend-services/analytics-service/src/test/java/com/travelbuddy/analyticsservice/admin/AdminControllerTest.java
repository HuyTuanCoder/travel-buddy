package com.travelbuddy.analyticsservice.admin;

import com.travelbuddy.analyticsservice.service.QuarantineReplayService;
import com.travelbuddy.analyticsservice.service.QuarantineReplayService.ReplayReport;
import com.travelbuddy.analyticsservice.service.RebuildService;
import com.travelbuddy.analyticsservice.service.RebuildService.RebuildReport;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Map;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Verifies local operator endpoints serialize rebuild and quarantine replay summaries cleanly.
 */
class AdminControllerTest {

  private final RebuildService rebuildService = mock(RebuildService.class);
  private final QuarantineReplayService replayService = mock(QuarantineReplayService.class);
  private final MockMvc mockMvc = MockMvcBuilders
      .standaloneSetup(new AdminController(rebuildService, replayService))
      .build();

  @Test
  void rebuildReturnsReport() throws Exception {
    when(rebuildService.rebuildFacts())
        .thenReturn(new RebuildReport(5, true, Map.of("TripCreated", 2L), Map.of("TripCreated", 2L)));

    mockMvc.perform(post("/admin/rebuild"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.eventsReplayed").value(5))
        .andExpect(jsonPath("$.countsMatch").value(true));
  }

  @Test
  void replayPassesReasonAndReturnsReport() throws Exception {
    when(replayService.replayByReason("missing stopType"))
        .thenReturn(new ReplayReport(3, 2, 1, 0));

    mockMvc.perform(post("/admin/quarantine/replay").param("reason", "missing stopType"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.attempted").value(3))
        .andExpect(jsonPath("$.accepted").value(2))
        .andExpect(jsonPath("$.duplicate").value(1));
  }
}
