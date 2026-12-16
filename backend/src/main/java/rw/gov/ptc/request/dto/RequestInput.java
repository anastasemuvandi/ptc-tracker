package rw.gov.ptc.request.dto;

import java.time.LocalDate;
import java.util.UUID;

/**
 * A consultant's request; {@code committeeId} is the tender committee they address it to (needed to submit),
 * {@code contractId} one of the contracts of their financing agency (needed for an amendment or extension).
 * An extension also gives the {@code requestedCompletionDate} and the {@code extensionGround} (a configured
 * ground code); its description is the details of the ground.
 */
public record RequestInput(String itemType, String title, String description, UUID contractId, String tenderRef,
                           UUID committeeId, LocalDate requestedCompletionDate, String extensionGround,
                           String extensionGroundOther, Long version) {
}
