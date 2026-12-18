package rw.gov.ptc.session.dto;

/** A status change; {@code reason} is required to open a session before its scheduled time. */
public record StatusRequest(String status, String reason) {
}
