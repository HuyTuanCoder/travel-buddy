package com.travelbuddy.itineraryservice.dto;

import com.travelbuddy.itineraryservice.model.StopType;

import java.math.BigDecimal;
import java.time.LocalTime;

/**
 * Partial update request for an existing stop (PATCH semantics on a PUT).
 *
 * <p>A field left out of the JSON is not changed. Arrival time, departure time, cost and notes can be
 * cleared by sending them as {@code null}: Jackson calls the setter for an explicit null but not for a
 * missing field, so each setter records that its field was sent.
 */
public class UpdateStopRequest {

  private String googlePlaceId;
  private StopType stopType;
  private LocalTime arrivalTime;
  private LocalTime departureTime;
  private BigDecimal estimatedCost;
  private String userNotes;

  private boolean arrivalTimeSent;
  private boolean departureTimeSent;
  private boolean estimatedCostSent;
  private boolean userNotesSent;

  public UpdateStopRequest() {}

  public String getGooglePlaceId() { return googlePlaceId; }
  public void setGooglePlaceId(String googlePlaceId) { this.googlePlaceId = googlePlaceId; }

  public StopType getStopType() { return stopType; }
  public void setStopType(StopType stopType) { this.stopType = stopType; }

  public LocalTime getArrivalTime() { return arrivalTime; }
  public void setArrivalTime(LocalTime arrivalTime) {
    this.arrivalTime = arrivalTime;
    this.arrivalTimeSent = true;
  }
  public boolean hasArrivalTime() { return arrivalTimeSent; }

  public LocalTime getDepartureTime() { return departureTime; }
  public void setDepartureTime(LocalTime departureTime) {
    this.departureTime = departureTime;
    this.departureTimeSent = true;
  }
  public boolean hasDepartureTime() { return departureTimeSent; }

  public BigDecimal getEstimatedCost() { return estimatedCost; }
  public void setEstimatedCost(BigDecimal estimatedCost) {
    this.estimatedCost = estimatedCost;
    this.estimatedCostSent = true;
  }
  public boolean hasEstimatedCost() { return estimatedCostSent; }

  public String getUserNotes() { return userNotes; }
  public void setUserNotes(String userNotes) {
    this.userNotes = userNotes;
    this.userNotesSent = true;
  }
  public boolean hasUserNotes() { return userNotesSent; }

  @Override
  public String toString() {
    return "UpdateStopRequest{googlePlaceId='" + googlePlaceId + "', stopType=" + stopType + "}";
  }
}
