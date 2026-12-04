package rw.gov.ptc.institution.service;

import rw.gov.ptc.institution.entity.AppUser;
import rw.gov.ptc.institution.enums.RequesterPosition;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Onboarding and offboarding of the consultants (and acting PMs) who send
 * requests to the PTC (role REQUESTER), done by the Chief Budget Manager alone. Access runs over a period: it
 * opens on {@code accessFrom} (today when not given); short-term access
 * closes after {@code accessUntil}, long-term access lasts until it is ended.
 */
public interface RequesterAccessService {

    /** Checks a category and period before an invitation is sent. */
    void validate(String category, LocalDate accessFrom, LocalDate accessUntil);

    /** The position, required when registering someone (400 user.requester_position_required). */
    RequesterPosition position(String position);

    /** The code of an active agency of the CBM's register, required when registering someone (400 user.requester_agency_required). */
    String agency(String code);

    /**
     * An agency run by employees (e.g. Government of Rwanda) takes Procurement Officers and Procurement
     * Specialists only (400 user.position_not_for_agency). Codes are checked by {@link #position} and {@link #agency}.
     */
    void checkPositionForAgency(RequesterPosition position, String agency);

    /** Sets the access period, and the position and financing agency when given. */
    AppUser apply(UUID userId, String category, LocalDate accessFrom, LocalDate accessUntil, String position, String agency);

    /**
     * The signed-in consultant within their access period (403 request.access_not_started,
     * request.access_ended), for anything a consultant does.
     */
    AppUser requireActiveConsultant();

    /**
     * Gives an existing account of the institution request access over a period:
     * sets the access and adds the REQUESTER role. A requester-only account that
     * was disabled when its earlier access ended is reactivated.
     */
    AppUser grant(UUID userId, String category, LocalDate accessFrom, LocalDate accessUntil, String position, String agency,
                  UUID actor);

    /** Ends request access now: the role goes, or the account if it was the only role. */
    void end(UUID userId, UUID actor);

    /** Ends requester access past its date in every institution. */
    void offboardExpiredEverywhere();

    int offboardExpired(LocalDate today);
}
