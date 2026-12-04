package rw.gov.ptc.institution.enums;

/**
 * Position of a person registered by the CBM to send requests to the PTC.
 * Values match the database CHECK constraint.
 */
public enum RequesterPosition {
    PROJECT_MANAGER,
    PROCUREMENT_SPECIALIST,
    PROCUREMENT_OFFICER,
    /** An employee acting as Project Manager where no PM consultant is available. */
    ACTING_PM
}
