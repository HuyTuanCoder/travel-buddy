package com.travelbuddy.itineraryservice.controller;

import com.travelbuddy.itineraryservice.dto.DestinationResponse;
import com.travelbuddy.itineraryservice.service.DestinationService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/itineraries/destinations")
public class DestinationController {

  private static final Logger log = LoggerFactory.getLogger(DestinationController.class);

  private final DestinationService destinationService;

  public DestinationController(DestinationService destinationService) {
    this.destinationService = destinationService;
  }

  // GET /itineraries/destinations — every place the caller has a trip to, with those trips
  @GetMapping
  public ResponseEntity<List<DestinationResponse>> listDestinations(@RequestHeader("X-User-Id") String userId) {
    log.info("[Controller] GET /itineraries/destinations | userId={}", userId);
    return ResponseEntity.ok(destinationService.listDestinations(userId));
  }
}
