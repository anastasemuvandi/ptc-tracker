package rw.gov.ptc.committee.service;

import rw.gov.ptc.committee.dto.CommitteeNameInput;
import rw.gov.ptc.committee.entity.CommitteeName;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The institution's committee names, kept by the CBM in Settings. */
public interface CommitteeNameService {

    /** Every name with its committees (one per period), for Settings and the creation dialog. */
    List<Map<String, Object>> list();

    CommitteeName create(CommitteeNameInput in);

    /** Corrects a name; the committees created from it take the new name, their code is kept. */
    CommitteeName rename(UUID id, CommitteeNameInput in);

    /** Removes a name no committee was created from. */
    void delete(UUID id);
}
