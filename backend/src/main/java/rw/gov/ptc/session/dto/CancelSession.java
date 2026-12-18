package rw.gov.ptc.session.dto;

import java.util.UUID;

/**
 * Cancelling a planned session that has an agenda: where its items go. {@code agenda}: NEXT (the committee's
 * next upcoming session), SESSION (the session named by {@code targetSessionId}) or NEW_SESSION (a session
 * scheduled now from {@code newSession}: kind, scheduledAt, location, shortNoticeReason). {@code reason}: optional.
 */
public record CancelSession(String agenda, UUID targetSessionId, SessionRequest newSession, String reason) {
}
