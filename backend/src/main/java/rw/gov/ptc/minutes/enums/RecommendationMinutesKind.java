package rw.gov.ptc.minutes.enums;

import java.util.Arrays;
import java.util.Optional;

/**
 * The minutes of recommendation the system can generate for one decision, one layout per kind of item.
 * Items of other types have none yet: their minutes are uploaded by an officer.
 */
public enum RecommendationMinutesKind {
    /** Type B: ToR / tender document review report. */
    TOR_REVIEW("B");

    public final String itemType;

    RecommendationMinutesKind(String itemType) {
        this.itemType = itemType;
    }

    public static Optional<RecommendationMinutesKind> forItemType(String itemType) {
        return Arrays.stream(values()).filter(k -> k.itemType.equals(itemType == null ? null : itemType.trim())).findFirst();
    }
}
