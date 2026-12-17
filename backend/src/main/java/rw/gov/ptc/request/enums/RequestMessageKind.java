package rw.gov.ptc.request.enums;

import java.util.Set;

/**
 * One step of the exchange between the committee and the requester once a
 * request is a file. Values match the database CHECK constraint.
 */
public enum RequestMessageKind {
    /** Officer: sends the committee's issued decision (its voted recommendation), with an optional note. */
    DECISION,
    /** Earlier outcome, chosen by hand: approved. Kept for messages sent before DECISION; no longer sent. */
    APPROVED,
    /** Earlier outcome, chosen by hand: not approved, with reasons. Kept for earlier messages; no longer sent. */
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

    public static final Set<RequestMessageKind> OUTCOMES = Set.of(DECISION, APPROVED, NOT_APPROVED);
    public static final Set<RequestMessageKind> ASKS = Set.of(CLARIFICATION_NEEDED, DOCUMENTS_NEEDED);
    /** What the requester may accept or ask about. */
    public static final Set<RequestMessageKind> ANSWERABLE = Set.of(DECISION, APPROVED, NOT_APPROVED, ANSWER);
}
