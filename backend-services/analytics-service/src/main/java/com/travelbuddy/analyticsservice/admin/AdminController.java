package com.travelbuddy.analyticsservice.admin;

import com.travelbuddy.analyticsservice.service.QuarantineReplayService;
import com.travelbuddy.analyticsservice.service.QuarantineReplayService.ReplayReport;
import com.travelbuddy.analyticsservice.service.RebuildService;
import com.travelbuddy.analyticsservice.service.RebuildService.RebuildReport;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Local operator endpoints for rebuilding derived facts and replaying quarantined events.
 *
 * <p>Intentionally <em>not</em> routed by {@code api-gateway}, so these endpoints are reachable
 * only inside the Docker network or via local port-forward.
 */
@RestController
@RequestMapping("/admin")
public class AdminController {

  private final RebuildService rebuildService;
  private final QuarantineReplayService quarantineReplayService;

  public AdminController(
      RebuildService rebuildService,
      QuarantineReplayService quarantineReplayService) {
    this.rebuildService = rebuildService;
    this.quarantineReplayService = quarantineReplayService;
  }

  @PostMapping("/rebuild")
  public RebuildReport rebuild() {
    return rebuildService.rebuildFacts();
  }

  @PostMapping("/quarantine/replay")
  public ReplayReport replayQuarantine(@RequestParam("reason") String reason) {
    return quarantineReplayService.replayByReason(reason);
  }
}
