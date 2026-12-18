package rw.gov.ptc.request.service;

import rw.gov.ptc.request.dto.AcceptRequest;
import rw.gov.ptc.request.dto.MessageInput;
import rw.gov.ptc.request.dto.RequestInput;
import rw.gov.ptc.request.dto.ScheduleRequest;
import rw.gov.ptc.request.entity.PtcRequest;
import rw.gov.ptc.request.entity.RequestDocument;
import rw.gov.ptc.request.entity.RequestMessage;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Requests from employees outside the committee. A requester drafts a
 * request, attaches internal supporting documents, declares they hold no
 * bid documents or bidder prices, and submits it; a committee officer
 * accepts it as a file or returns it with a reason. The requester follows
 * the file's progress without seeing the committee's deliberation.
 */
public interface RequestService {

    List<Map<String, Object>> mine();

    /** Submitted and decided requests, for committee officers (and those who read every committee). */
    List<Map<String, Object>> inbox(String status);

    /** The institution's active tender committees a requester may address a request to. */
    List<Map<String, Object>> committees();

    /** The configured grounds a requester may give for an extension (type D). */
    List<String> grounds();

    Map<String, Object> detail(UUID id);

    PtcRequest create(RequestInput req);

    PtcRequest update(UUID id, RequestInput req);

    PtcRequest submit(UUID id, boolean declarationConfirmed);

    PtcRequest withdraw(UUID id);

    RequestDocument upload(UUID id, String fileName, String contentType, byte[] content);

    void deleteDocument(UUID id, UUID documentId);

    /** With content, for download by the requester or a reviewer. */
    RequestDocument document(UUID id, UUID documentId);

    /**
     * Officer of the request's committee, once its decision is issued and before it is sent:
     * attaches the signed minutes of the session that took it (declared free of bid content).
     */
    rw.gov.ptc.request.entity.RequestMinutes uploadMinutes(UUID id, String fileName, String contentType, byte[] content,
                                                           boolean declarationConfirmed);

    /**
     * Officer, as for {@link #uploadMinutes}: the system generates the minutes of recommendation from the
     * decision (for the kinds of item that have a layout) and attaches them.
     */
    rw.gov.ptc.request.entity.RequestMinutes generateMinutes(UUID id);

    /** Removes the attached minutes while the decision has not been sent. */
    void deleteMinutes(UUID id, UUID minutesId);

    /** With content: for the committee's reviewers, and for the requester once sent with the decision. */
    rw.gov.ptc.request.entity.RequestMinutes minutes(UUID id, UUID minutesId);

    /** With content: signed minutes of a file's request, for anyone who may read the file. */
    rw.gov.ptc.request.entity.RequestMinutes minutesForFile(UUID fileId, UUID minutesId);

    PtcRequest accept(UUID id, AcceptRequest req);

    /**
     * Accepts a submitted request as a file of the session's committee and
     * puts it on that session's agenda, in one step.
     */
    PtcRequest schedule(UUID id, ScheduleRequest req);

    PtcRequest returnToRequester(UUID id, String reason);

    /**
     * The exchange about the file once accepted. Officers send the outcome of
     * the issued recommendation (APPROVED, NOT_APPROVED), or ask, without a
     * vote, for a clarification or documents; they answer the requester's
     * questions. The requester replies to an ask, asks about an outcome, or
     * accepts it, which closes the file.
     */
    RequestMessage send(UUID id, MessageInput in);

    /** The request behind a file, if any, for the file's page. */
    Map<String, Object> forFile(UUID fileId);
}
