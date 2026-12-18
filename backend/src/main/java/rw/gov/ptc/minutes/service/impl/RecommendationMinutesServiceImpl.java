package rw.gov.ptc.minutes.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import rw.gov.ptc.common.ApiException;
import rw.gov.ptc.common.Time;
import rw.gov.ptc.institution.entity.Institution;
import rw.gov.ptc.institution.repository.InstitutionRepository;
import rw.gov.ptc.minutes.component.MinutesContentBuilder;
import rw.gov.ptc.minutes.component.MinutesDocxRenderer;
import rw.gov.ptc.minutes.component.RecommendationMinutesRenderer;
import rw.gov.ptc.minutes.dto.Download;
import rw.gov.ptc.minutes.dto.RecommendationAddressee;
import rw.gov.ptc.minutes.enums.RecommendationMinutesKind;
import rw.gov.ptc.minutes.service.RecommendationMinutesService;
import rw.gov.ptc.tenancy.TenantContext;

import java.io.IOException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class RecommendationMinutesServiceImpl implements RecommendationMinutesService {

    private static final DateTimeFormatter MONTH_YEAR = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH);
    private static final DateTimeFormatter PLAIN = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH);

    private final JdbcTemplate jdbc;
    private final MinutesContentBuilder builder;
    private final RecommendationMinutesRenderer renderer;
    private final InstitutionRepository institutions;

    public RecommendationMinutesServiceImpl(JdbcTemplate jdbc, MinutesContentBuilder builder,
                                            RecommendationMinutesRenderer renderer, InstitutionRepository institutions) {
        this.jdbc = jdbc;
        this.builder = builder;
        this.renderer = renderer;
        this.institutions = institutions;
    }

    @Override
    public Optional<RecommendationMinutesKind> kindFor(String itemType) {
        return RecommendationMinutesKind.forItemType(itemType);
    }

    @Override
    public Download generate(UUID decisionId, RecommendationAddressee to) {
        Map<String, Object> d = jdbc.queryForList("""
                SELECT d.session_id, d.item_type, d.status, d.issued_at, a.position
                  FROM decision d JOIN agenda_item a ON a.id = d.agenda_item_id
                 WHERE d.id = ?
                """, decisionId).stream().findFirst().orElseThrow(() -> ApiException.notFound("Decision"));
        if (!"ISSUED".equals(d.get("status"))) {
            throw ApiException.rule("request.recommendation_not_issued",
                    "The committee's recommendation must be voted and issued first");
        }
        String itemType = ((String) d.get("item_type")).trim();
        RecommendationMinutesKind kind = kindFor(itemType).orElseThrow(() -> ApiException.rule(
                "minutes.generation_unsupported", "Minutes of this kind of item cannot be generated yet: upload them",
                Map.of("itemType", itemType)));
        ObjectNode content = builder.build((UUID) d.get("session_id"));
        int position = (Integer) d.get("position");
        JsonNode item = null;
        for (JsonNode i : content.path("items")) {
            if (i.path("position").asInt() == position) {
                item = i;
            }
        }
        if (item == null) {
            throw ApiException.notFound("Agenda item");
        }
        Object at = d.get("issued_at");
        Instant issuedAt = at instanceof Timestamp ts ? ts.toInstant()
                : at instanceof java.time.OffsetDateTime o ? o.toInstant() : Instant.now();
        Map<String, String> request = new HashMap<>();
        request.put("requestNumber", to.requestNumber());
        request.put("submittedOn", to.submittedAt() == null ? "" : PLAIN.format(Time.localDate(to.submittedAt())));
        request.put("requesterName", to.requesterName());
        request.put("requesterPosition", to.requesterPosition());
        request.put("title", to.title());
        request.put("tenderRef", to.tenderRef());
        request.put("fileNumber", to.fileNumber());
        request.put("issuedOn", ordinal(Time.localDate(issuedAt)));
        Institution inst = institutions.findById(TenantContext.requireInstitution())
                .orElseThrow(() -> ApiException.notFound("Institution"));
        try {
            byte[] bytes = renderer.render(kind, content, item, request, inst.minutesTemplateDocx,
                    new MinutesDocxRenderer.Style(inst.minutesFontFamily, inst.minutesFontSize, inst.minutesLetterhead));
            String name = "Minutes-of-recommendation-" + to.fileNumber().replaceAll("[^A-Za-z0-9._-]+", "-") + ".docx";
            return new Download(name, bytes);
        } catch (IOException e) {
            throw new IllegalStateException("Could not render the minutes of recommendation", e);
        }
    }

    /** "16th November 2026", as in the institution's letters. */
    static String ordinal(LocalDate date) {
        int day = date.getDayOfMonth();
        String suffix = day >= 11 && day <= 13 ? "th" : switch (day % 10) {
            case 1 -> "st";
            case 2 -> "nd";
            case 3 -> "rd";
            default -> "th";
        };
        return day + suffix + " " + MONTH_YEAR.format(date);
    }
}
