package rw.gov.ptc.minutes.service;

import rw.gov.ptc.minutes.dto.Download;
import rw.gov.ptc.minutes.dto.RecommendationAddressee;
import rw.gov.ptc.minutes.enums.RecommendationMinutesKind;

import java.util.Optional;
import java.util.UUID;

/** Minutes of recommendation the system generates for one issued decision, when its kind of item has a layout. */
public interface RecommendationMinutesService {

    Optional<RecommendationMinutesKind> kindFor(String itemType);

    /** The .docx for an issued decision, addressed to the requester; 422 when its item type has no layout yet. */
    Download generate(UUID decisionId, RecommendationAddressee to);
}
