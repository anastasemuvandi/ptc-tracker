package rw.gov.ptc.request.enums;

import java.util.Set;

/**
 * One step of the exchange between the committee and the requester once a
 * request is a file. Values match the database CHECK constraint.
 */
public enum RequestMessageKind {
    /** Officer: the issued recommendation approves the request. */
    APPROVED,
    /** Officer: the issued recommendation does not approve it, with reasons. */
    NOT_APPROVED,
    /** Officer, without a vote: a written question to the requester. */
    CLARIFICATION_NEEDED,
    /** Officer, without a vote: more supporting documents are needed. */
    DOCUMENTS_NEEDED,
    /** Officer: answer to the requester's question about an outcome. */
    ANSWER,
    /** Requester: answer to a clarification or documents request. */
    REPLY,
    /** Requester: a question about the outcome. */
    QUESTION,
    /** Requester: accepts the outcome, which closes the file. */
    ACCEPTED;

    public static final Set<RequestMessageKind> OUTCOMES = Set.of(APPROVED, NOT_APPROVED);
    public static final Set<RequestMessageKind> ASKS = Set.of(CLARIFICATION_NEEDED, DOCUMENTS_NEEDED);
    /** What the requester may accept or ask about. */
    public static final Set<RequestMessageKind> ANSWERABLE = Set.of(APPROVED, NOT_APPROVED, ANSWER);
}
