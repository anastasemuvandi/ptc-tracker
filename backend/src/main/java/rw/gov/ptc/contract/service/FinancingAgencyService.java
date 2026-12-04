package rw.gov.ptc.contract.service;

import rw.gov.ptc.contract.dto.FinancingAgencyRequest;
import rw.gov.ptc.contract.entity.FinancingAgency;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The CBM's register of agencies financing contracts. Everyone who reads
 * contracts sees it; only the CBM registers, renames or deactivates agencies.
 */
public interface FinancingAgencyService {

    /** Every agency, with its number of contracts ({@code contractCount}). */
    List<Map<String, Object>> list();

    FinancingAgency create(FinancingAgencyRequest req);

    FinancingAgency update(UUID id, FinancingAgencyRequest req);

    /** The active agency with this code (case-insensitive), for a contract. */
    FinancingAgency requireActive(String code);
}
