package rw.gov.ptc.committee.dto;

/** A committee name the CBM adds or corrects in Settings; the code is derived from it. */
public record CommitteeNameInput(String name, Long version) {
}
