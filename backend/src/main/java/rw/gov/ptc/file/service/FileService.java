package rw.gov.ptc.file.service;

import rw.gov.ptc.file.dto.FileRequest;
import rw.gov.ptc.file.dto.Filter;
import rw.gov.ptc.file.entity.ProcFile;
import rw.gov.ptc.file.entity.TableRequest;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The files register: what is assigned to which committee and how far it has got. */
public interface FileService {

    /** Reads are limited to committees the user sits on, unless CBM / admin / read-only. */
    ProcFile get(UUID id);

    List<Map<String, Object>> list(Filter f);

    ProcFile create(FileRequest req);

    /**
     * Registers the file of an accepted request: like {@link #create}, except that an
     * amendment or extension may have no contract when the requester named none that
     * is in the register.
     */
    ProcFile createFromRequest(FileRequest req);

    Map<String, Object> detail(UUID id);

    /**
     * For an amendment or extension on a contract: {contractEnd, marginDays, maxTarget, defaultTarget, urgent}; the
     * target may not go beyond maxTarget. Null for other files or a contract without a completion date.
     */
    Map<String, Object> contractTarget(String itemType, UUID contractId, java.time.LocalDate received);

    ProcFile update(UUID id, FileRequest req);

    /** Changes the target date of an open file, with the reason; the contract limit applies. */
    ProcFile changeTarget(UUID id, rw.gov.ptc.file.dto.TargetRequest req);

    ProcFile changeStage(UUID id, String toStage, String note);

    ProcFile reassign(UUID id, UUID toCommitteeId, String reason);

    ProcFile assignOfficer(UUID id, UUID officerId, String financialYear);

    TableRequest requestTabling(UUID fileId, String reason);

    List<Map<String, Object>> tableRequests(UUID committeeId, String status);

    TableRequest decideTabling(UUID requestId, boolean accept, String note, UUID sessionId);
}
