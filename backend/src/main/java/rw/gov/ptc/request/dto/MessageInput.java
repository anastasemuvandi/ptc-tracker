package rw.gov.ptc.request.dto;

/**
 * A message about a request's file. Officers: APPROVED, NOT_APPROVED,
 * CLARIFICATION_NEEDED, DOCUMENTS_NEEDED, ANSWER. Requester: REPLY,
 * QUESTION, ACCEPTED. The declaration covers documents added with a reply.
 */
public record MessageInput(String kind, String message, Boolean declarationConfirmed) {
}
