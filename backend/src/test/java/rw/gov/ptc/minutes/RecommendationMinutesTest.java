package rw.gov.ptc.minutes;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.poi.xwpf.extractor.XWPFWordExtractor;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.RequestBuilder;
import rw.gov.ptc.auth.api.IdentityAdmin;
import rw.gov.ptc.auth.api.InstitutionRole;
import rw.gov.ptc.auth.internal.TestActors;
import rw.gov.ptc.auth.internal.TestActors.Actor;
import rw.gov.ptc.common.Time;
import rw.gov.ptc.support.IntegrationTest;
import rw.gov.ptc.support.Owner;
import rw.gov.ptc.support.TestBeans;

import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The system generates the ToR review minutes of recommendation for one decision, to send to the requester. */
@AutoConfigureMockMvc
class RecommendationMinutesTest extends IntegrationTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper json;
    @Autowired
    IdentityAdmin identity;
    @Autowired
    TestBeans.CapturingMailer mailer;

    TestActors actors;

    private JsonNode call(RequestBuilder b) throws Exception {
        MvcResult r = mvc.perform(b).andReturn();
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(200);
        return actors.body(r);
    }

    @Test
    void torReviewMinutesAreGeneratedForTheDecision() throws Exception {
        actors = new TestActors(mvc, json, identity, mailer);
        UUID inst = TestActors.newInstitution("RM");
        Actor cbm = actors.login(actors.user(inst, Set.of(InstitutionRole.CBM), false, null));
        UUID committee = UUID.fromString(call(actors.post_(cbm, actors.committee(cbm, "PTC T", Time.today()),
                "/api/committees")).get("id").asText());
        Actor chair = actors.user(inst, Set.of(), false, null);
        Actor sec = actors.user(inst, Set.of(), true, null);
        Actor member = actors.user(inst, Set.of(), false, null);
        Actor away = actors.user(inst, Set.of(), false, null);
        for (Object[] seat : new Object[][]{{chair, "CHAIRPERSON"}, {sec, "SECRETARY"}, {member, "MEMBER"}, {away, "MEMBER"}}) {
            call(actors.post_(cbm, Map.of("appointmentRef", "PTC/APPT/2026/01", "userId", ((Actor) seat[0]).userId,
                    "role", seat[1]), "/api/committees/{id}/members", committee));
            actors.login((Actor) seat[0]);
        }
        Actor requester = actors.user(inst, Set.of(InstitutionRole.REQUESTER), false, null);
        call(actors.post_(cbm, Map.of("code", "AFD", "name", "Agence Française de Développement"), "/api/financing-agencies"));
        call(actors.put_(cbm, Map.of("category", "LONG_TERM", "position", "PROJECT_MANAGER", "financingAgency", "AFD"),
                "/api/users/{id}/requester-access", requester.userId));
        actors.login(requester);
        actors.delegate(chair, committee, sec);

        String id = call(actors.post_(requester, Map.of("itemType", "B", "title", "ToR for the feasibility study",
                "description", "Please review the attached ToR", "tenderRef", "T-2026-07", "committeeId", committee),
                "/api/requests")).get("id").asText();
        call(actors.post_(requester, Map.of("declarationConfirmed", true), "/api/requests/{id}/submit", id));
        String session = call(actors.post_(chair, Map.of("committeeId", committee, "kind", "ORDINARY",
                "scheduledAt", Instant.now().plus(2, ChronoUnit.HOURS).toString(), "location", "Board room",
                "shortNoticeReason", "The ToR must be published this week"), "/api/sessions")).get("id").asText();
        String fileId = call(actors.post_(sec, Map.of("sessionId", session, "activities", List.of("DOCUMENT_REVIEW")),
                "/api/requests/{id}/schedule", id)).get("fileId").asText();
        call(actors.post_(away, Map.of("kind", "ON_LEAVE", "reason", "Annual leave"), "/api/sessions/{id}/apologies", session));
        call(actors.post_(sec, Map.of("status", "IN_PROGRESS", "reason", "Members available early"), "/api/sessions/{id}/status", session));
        String act = call(actors.get_(sec, "/api/sessions/{id}", session)).get("agenda").get(0).get("activities").get(0)
                .get("id").asText();
        call(actors.put_(sec, Map.of("text", "The scope of deliverables needs a clearer timeline."),
                "/api/sessions/{id}/activities/{a}/minutes", session, act));
        UUID item = Owner.jdbc().queryForObject("SELECT id FROM agenda_item WHERE file_id = ?", UUID.class, UUID.fromString(fileId));
        UUID decision = UUID.fromString(call(actors.post_(sec, Map.of("recommendationCode", "WITH_CHANGES",
                "recommendationText", "Add a timeline for each deliverable."), "/api/agenda-items/{id}/decision", item))
                .get("id").asText());

        // Not before the decision is issued.
        mvc.perform(actors.post_(sec, Map.of(), "/api/requests/{id}/minutes/generate", id))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("request.minutes_not_now"));
        Owner.jdbc().update("UPDATE decision SET status = 'ISSUED', issued_at = now(), issued_by = ?, votes_for = 3 WHERE id = ?",
                chair.userId, decision);
        assertThat(call(actors.get_(sec, "/api/requests/{id}", id)).get("exchange").get("canGenerateMinutes").asBoolean()).isTrue();
        mvc.perform(actors.post_(member, Map.of(), "/api/requests/{id}/minutes/generate", id)).andExpect(status().isForbidden());

        JsonNode generated = call(actors.post_(sec, Map.of(), "/api/requests/{id}/minutes/generate", id));
        assertThat(generated.get("source").asText()).isEqualTo("GENERATED");
        JsonNode pending = call(actors.get_(sec, "/api/requests/{id}", id)).get("exchange").get("pendingMinutes");
        assertThat(pending.get("source").asText()).isEqualTo("GENERATED");
        mvc.perform(actors.post_(chair, Map.of(), "/api/requests/{id}/minutes/generate", id))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("request.minutes_attached"));

        byte[] docx = mvc.perform(actors.get_(sec, "/api/requests/{id}/minutes/{m}", id, generated.get("id").asText()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        String text;
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(docx));
             XWPFWordExtractor x = new XWPFWordExtractor(doc)) {
            text = x.getText();
        }
        String requesterName = Owner.jdbc().queryForObject("SELECT full_name FROM app_user WHERE id = ?", String.class,
                requester.userId);
        String awayName = Owner.jdbc().queryForObject("SELECT full_name FROM app_user WHERE id = ?", String.class, away.userId);
        assertThat(text)
                .contains("MINUTES OF RECOMMENDATION: REVIEW OF THE TERMS OF REFERENCE")
                .contains("To: " + requesterName + ", Project Manager")
                .contains("Subject: Recommendation on the Terms of Reference for ToR for the feasibility study")
                .contains("(tender reference T-2026-07)")
                .contains("Board room")
                .contains("The scope of deliverables needs a clearer timeline.")
                .contains("The committee recommends the Terms of Reference with the changes below.")
                .contains("Add a timeline for each deliverable.")
                .contains("NAMES").contains("SIGNATURE")
                .contains("Chairperson – PTCT")
                .contains(awayName).contains("On leave");
        assertThat(text).doesNotContain(UUID.fromString(fileId).toString());

        // The officer may replace it with an uploaded copy, or send it as generated.
        call(actors.post_(sec, Map.of("kind", "DECISION"), "/api/requests/{id}/messages", id));
        JsonNode sent = call(actors.get_(requester, "/api/requests/{id}", id)).get("messages").get(0);
        assertThat(sent.get("minutes").get("source").asText()).isEqualTo("GENERATED");
        mvc.perform(actors.get_(requester, "/api/requests/{id}/minutes/{m}", id, generated.get("id").asText()))
                .andExpect(status().isOk());
    }
}
