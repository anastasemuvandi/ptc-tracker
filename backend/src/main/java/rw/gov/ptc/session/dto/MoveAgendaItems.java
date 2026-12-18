package rw.gov.ptc.session.dto;

import java.util.List;
import java.util.UUID;

/**
 * Postponing some items of a session's agenda: the items, and where they go, as in {@link CancelSession}.
 * {@code reason}: optional, kept in the audit.
 */
public record MoveAgendaItems(List<UUID> itemIds, String agenda, UUID targetSessionId, SessionRequest newSession, String reason) {
}
