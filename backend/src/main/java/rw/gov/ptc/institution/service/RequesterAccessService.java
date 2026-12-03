package rw.gov.ptc.institution.service;

import rw.gov.ptc.institution.entity.AppUser;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Onboarding and offboarding of requesters, done by the institution
 * administrator or the Chief Budget Manager. Access runs over a period: it
 * opens on {@code accessFrom} (today when not given); short-term access
 * closes after {@code accessUntil}, long-term access lasts until it is ended.
 */
public interface RequesterAccessService {

    /** Checks a category and period before an invitation is sent. */
    void validate(String category, LocalDate accessFrom, LocalDate accessUntil);

    AppUser apply(UUID userId, String category, LocalDate accessFrom, LocalDate accessUntil);

    /**
     * Gives an existing account of the institution request access over a period:
     * sets the access and adds the REQUESTER role. A requester-only account that
     * was disabled when its earlier access ended is reactivated.
     */
    AppUser grant(UUID userId, String category, LocalDate accessFrom, LocalDate accessUntil, UUID actor);

    /** Ends request access now: the role goes, or the account if it was the only role. */
    void end(UUID userId, UUID actor);

    /** Ends requester access past its date in every institution. */
    void offboardExpiredEverywhere();

    int offboardExpired(LocalDate today);
}
