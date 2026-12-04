package rw.gov.ptc.contract.dto;

/** Registers an agency (code and name), or renames, deactivates or reactivates one (name, active). */
public record FinancingAgencyRequest(String code, String name, Boolean active, Long version) {
}
