package rw.gov.ptc.session;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.RequestBuilder;
import rw.gov.ptc.auth.api.IdentityAdmin;
import rw.gov.ptc.auth.api.InstitutionRole;
import rw.gov.ptc.auth.internal.TestActors;
import rw.gov.ptc.auth.internal.TestActors.Actor;
import rw.gov.ptc.common.Ids;
import rw.gov.ptc.common.Time;
import rw.gov.ptc.support.IntegrationTest;
import rw.gov.ptc.support.TestBeans;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Minutes written per agenda activity, and review documents (e.g. a ToR) attached to a file. */
@AutoConfigureMockMvc
class ActivityMinutesAndDocumentsTest extends IntegrationTest {

    private static final byte[] PDF = "%PDF-1.4\n% draft terms of reference\n".getBytes(StandardCharsets.US_ASCII);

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

    private RequestBuilder upload(Actor a, String fileId, boolean declared) {
        return multipart("/api/files/{id}/documents", fileId)
                .file(new MockMultipartFile("file", "ToR-feasibility.pdf", "application/pdf", PDF))
                .param("declarationConfirmed", String.valueOf(declared))
                .header("Authorization", "Bearer " + a.token).header("Idempotency-Key", Ids.newId().toString());
    }

    @Test
    void officersWriteActivityMinutesAndAttachReviewDocuments() throws Exception {
        actors = new TestActors(mvc, json, identity, mailer);
        UUID inst = TestActors.newInstitution("AM");
        Actor cbm = actors.login(actors.user(inst, Set.of(InstitutionRole.CBM), false, null));
        UUID committee = UUID.fromString(call(actors.post_(cbm, actors.committee(cbm, "PTC M", Time.today()),
                "/api/committees")).get("id").asText());
        Actor chair = actors.user(inst, Set.of(), false, null);
        Actor sec = actors.user(inst, Set.of(), true, null);
        Actor member = actors.user(inst, Set.of(), false, null);
        call(actors.post_(cbm, Map.of("appointmentRef", "PTC/APPT/2026/01", "userId", chair.userId, "role", "CHAIRPERSON"), "/api/committees/{id}/members", committee));
        call(actors.post_(cbm, Map.of("appointmentRef", "PTC/APPT/2026/01", "userId", sec.userId, "role", "SECRETARY"), "/api/committees/{id}/members", committee));
        call(actors.post_(cbm, Map.of("appointmentRef", "PTC/APPT/2026/01", "userId", member.userId, "role", "MEMBER"), "/api/committees/{id}/members", committee));
        actors.login(chair);
        actors.login(sec);
        // The Chairperson hands officer work to the Secretary.
        actors.delegate(chair, committee, sec);
        actors.login(member);

        String file = call(actors.post_(sec, Map.of("committeeId", committee, "itemType", "B",
                "title", "ToR for the feasibility study"), "/api/files")).get("id").asText();

        // ---- review documents: officers only, with the declaration; members read them
        mvc.perform(upload(sec, file, false))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("file_document.declaration_required"));
        mvc.perform(upload(member, file, true)).andExpect(status().isForbidden());
        String doc = call(upload(sec, file, true)).get("id").asText();
        JsonNode docs = call(actors.get_(member, "/api/files/{id}/documents", file));
        assertThat(docs).hasSize(1);
        assertThat(docs.get(0).get("fileName").asText()).isEqualTo("ToR-feasibility.pdf");
        MvcResult dl = mvc.perform(actors.get_(member, "/api/files/{id}/documents/{d}", file, doc)).andReturn();
        assertThat(dl.getResponse().getStatus()).isEqualTo(200);
        assertThat(dl.getResponse().getContentAsByteArray()).isEqualTo(PDF);

        // ---- minutes per activity: once the session has opened, by officers
        String session = call(actors.post_(chair, Map.of("committeeId", committee, "kind", "ORDINARY",
                "scheduledAt", Instant.now().plus(2, ChronoUnit.HOURS).toString(),
                "shortNoticeReason", "The ToR must be published this week",
                "items", List.of(Map.of("fileId", file, "activities", List.of("DOCUMENT_REVIEW")))), "/api/sessions")).get("id").asText();
        JsonNode activity = call(actors.get_(sec, "/api/sessions/{id}", session)).get("agenda").get(0).get("activities").get(0);
        String act = activity.get("id").asText();
        Map<String, Object> text = Map.of("text", "The committee reviewed the ToR and asked for a clearer scope of deliverables.");
        mvc.perform(actors.put_(sec, text, "/api/sessions/{id}/activities/{a}/minutes", session, act))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("activity.minutes_not_open"));
        call(actors.post_(sec, Map.of("status", "IN_PROGRESS", "reason", "Members available early"), "/api/sessions/{id}/status", session));
        mvc.perform(actors.put_(member, text, "/api/sessions/{id}/activities/{a}/minutes", session, act))
                .andExpect(status().isForbidden());
        call(actors.put_(sec, text, "/api/sessions/{id}/activities/{a}/minutes", session, act));
        JsonNode written = call(actors.get_(member, "/api/sessions/{id}", session)).get("agenda").get(0).get("activities").get(0);
        assertThat(written.get("minutesText").asText()).startsWith("The committee reviewed the ToR");

        // ---- the session minutes carry each activity's minutes and the documents reviewed
        call(actors.post_(sec, Map.of(), "/api/sessions/{id}/minutes/generate", session));
        String content = call(actors.get_(sec, "/api/sessions/{id}/minutes", session)).get("minutes").get("content").toString();
        assertThat(content).contains("clearer scope of deliverables").contains("ToR-feasibility.pdf");
    }
}
