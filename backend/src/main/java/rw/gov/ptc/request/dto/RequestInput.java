package rw.gov.ptc.request.dto;

import java.util.UUID;

/** A requester's request; {@code committeeId} is the tender committee they address it to (needed to submit). */
public record RequestInput(String itemType, String title, String description, String contractRef, String tenderRef,
                           UUID committeeId, Long version) {
}
