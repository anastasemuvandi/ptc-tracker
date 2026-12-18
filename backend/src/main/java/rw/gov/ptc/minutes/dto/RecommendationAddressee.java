package rw.gov.ptc.minutes.dto;

import java.time.Instant;

/** Who the minutes of recommendation answer: the request and its requester. */
public record RecommendationAddressee(String requestNumber, Instant submittedAt, String requesterName,
                                      String requesterPosition, String title, String tenderRef, String fileNumber) {
}
