package rw.gov.ptc.contract.dto;

/**
 * Registers an agency (code and name), or renames, deactivates or reactivates one (name, active);
 * {@code employeesOnly} marks an agency whose projects are run by employees, not consultants.
 */
public record FinancingAgencyRequest(String code, String name, Boolean active, Boolean employeesOnly, Long version) {
}
