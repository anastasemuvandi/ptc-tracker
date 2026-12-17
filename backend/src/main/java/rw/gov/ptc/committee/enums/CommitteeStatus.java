package rw.gov.ptc.committee.enums;

/** Lifecycle of a committee. Values match the database CHECK constraint. */
public enum CommitteeStatus {
    ACTIVE,
    /** Its period has run its course; the next committee of the same name may follow. */
    ENDED,
    DISSOLVED
}
