package rw.gov.ptc.request;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.ResultActions;
import rw.gov.ptc.auth.api.IdentityAdmin;
import rw.gov.ptc.auth.api.InstitutionRole;
import rw.gov.ptc.auth.internal.TestActors;
import rw.gov.ptc.auth.internal.TestActors.Actor;
import rw.gov.ptc.common.Ids;
import rw.gov.ptc.common.Time;
import rw.gov.ptc.support.IntegrationTest;
import rw.gov.ptc.support.Owner;
import rw.gov.ptc.support.TestBeans;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A file from a request is answered to the requester, not the CBM: officers ask for a
 * clarification or documents, or send the issued recommendation's outcome; the requester
 * answers, asks about the outcome, and accepts it, which closes the file.
 */
@AutoConfigureMockMvc
class RequestOutcomeTest extends IntegrationTest {

    private static final byte[] PDF = "%PDF-1.4\n% supporting memo\n".getBytes(StandardCharsets.US_ASCII);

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

    private RequestBuilder upload(Actor a, String requestId) {
        return multipart("/api/requests/{id}/documents", requestId)
                .file(new MockMultipartFile("file", "memo.pdf", "application/pdf", PDF))
                .header("Authorization", "Bearer " + a.token).header("Idempotency-Key", Ids.newId().toString());
    }

    private RequestBuilder uploadMinutes(Actor a, String requestId, boolean declared) {
        return multipart("/api/requests/{id}/minutes", requestId)
                .file(new MockMultipartFile("file", "signed-minutes.pdf", "application/pdf", PDF))
                .param("declarationConfirmed", String.valueOf(declared))
                .header("Authorization", "Bearer " + a.token).header("Idempotency-Key", Ids.newId().toString());
    }

    private ResultActions send(Actor a, String requestId, String kind, String message, Boolean declared) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("kind", kind);
        if (message != null) body.put("message", message);
        if (declared != null) body.put("declarationConfirmed", declared);
        return mvc.perform(actors.post_(a, body, "/api/requests/{id}/messages", requestId));
    }

    private String stage(Actor requester, String id) throws Exception {
        return call(actors.get_(requester, "/api/requests/{id}", id)).get("file").get("stage").asText();
    }

    private String turn(Actor a, String id) throws Exception {
        return call(actors.get_(a, "/api/requests/{id}", id)).get("exchange").get("state").asText();
    }

    @Test
    void committeeAnswersTheRequester() throws Exception {
        actors = new TestActors(mvc, json, identity, mailer);
        UUID inst = TestActors.newInstitution("RO");
        Actor admin = actors.login(actors.user(inst, Set.of(InstitutionRole.INSTITUTION_ADMIN), false, null));
        Actor cbm = actors.login(actors.user(inst, Set.of(InstitutionRole.CBM), false, null));
        UUID committee = UUID.fromString(call(actors.post_(cbm, actors.committee(cbm, "PTC A", Time.today()),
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
        Actor requester = actors.user(inst, Set.of(InstitutionRole.REQUESTER), false, null);
        call(actors.post_(cbm, Map.of("code", "AFD", "name", "Agence Française de Développement"), "/api/financing-agencies"));
        call(actors.put_(cbm, Map.of("category", "LONG_TERM", "position", "PROJECT_MANAGER", "financingAgency", "AFD"),
                "/api/users/{id}/requester-access", requester.userId));
        actors.login(requester);
        String contract = call(actors.post_(requester, Map.of("contractRef", "CT-2026-045", "title", "Earthworks",
                "procurementType", "WORKS", "currency", "RWF", "originalValue", "250000000.00",
                "originalCompletionDate", "2027-03-31"), "/api/contracts")).get("id").asText();

        // An extension request names the new date asked for and the ground; the description gives its details.
        assertThat(call(actors.get_(requester, "/api/requests/extension-grounds")).toString()).contains("FORCE_MAJEURE");
        String id = call(actors.post_(requester, Map.of("itemType", "D", "title", "Extension of 45 days",
                "description", "Rains delayed the earthworks", "contractId", contract, "committeeId", committee), "/api/requests")).get("id").asText();
        mvc.perform(upload(requester, id)).andExpect(status().isOk());
        mvc.perform(actors.post_(requester, Map.of("declarationConfirmed", true), "/api/requests/{id}/submit", id))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("request.extension_date_required"));
        Map<String, Object> ext = new HashMap<>(Map.of("itemType", "D", "title", "Extension of 45 days",
                "description", "Rains delayed the earthworks", "contractId", contract, "committeeId", committee,
                "requestedCompletionDate", "2027-03-31", "extensionGround", "NOT_A_GROUND"));
        mvc.perform(actors.put_(requester, ext, "/api/requests/{id}", id))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("request.invalid_ground"));
        ext.put("extensionGround", "UNFORESEEN_PHYSICAL_CONDITIONS");
        // Not on or before the contract's current completion date (2027-03-31), not even in a draft.
        mvc.perform(actors.put_(requester, ext, "/api/requests/{id}", id))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("request.extension_date_not_later"));
        ext.put("requestedCompletionDate", "2027-03-30");
        mvc.perform(actors.put_(requester, ext, "/api/requests/{id}", id))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("request.extension_date_not_later"));
        ext.put("requestedCompletionDate", "2027-05-15");
        // The title is not asked for: the extension is named after its contract.
        ext.remove("title");
        assertThat(call(actors.put_(requester, ext, "/api/requests/{id}", id)).get("title").asText())
                .isEqualTo("Extension of contract CT-2026-045 — Earthworks");
        // "Other" is described in a few words before submission.
        ext.put("extensionGround", "OTHER");
        call(actors.put_(requester, ext, "/api/requests/{id}", id));
        mvc.perform(actors.post_(requester, Map.of("declarationConfirmed", true), "/api/requests/{id}/submit", id))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("request.extension_ground_other_required"));
        ext.put("extensionGroundOther", "x".repeat(201));
        mvc.perform(actors.put_(requester, ext, "/api/requests/{id}", id))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("request.extension_ground_other_too_long"));
        ext.put("extensionGroundOther", "Late design approval");
        assertThat(call(actors.put_(requester, ext, "/api/requests/{id}", id)).get("extensionGroundOther").asText())
                .isEqualTo("Late design approval");
        // A listed ground needs no description: it is dropped.
        ext.put("extensionGround", "UNFORESEEN_PHYSICAL_CONDITIONS");
        assertThat(call(actors.put_(requester, ext, "/api/requests/{id}", id)).get("extensionGroundOther").isNull()).isTrue();
        call(actors.post_(requester, Map.of("declarationConfirmed", true), "/api/requests/{id}/submit", id));
        // While the extension is in progress, no amendment of the same contract may be submitted.
        String parallel = call(actors.post_(requester, Map.of("itemType", "C", "description", "Extra drainage",
                "contractId", contract, "committeeId", committee), "/api/requests")).get("id").asText();
        mvc.perform(upload(requester, parallel)).andExpect(status().isOk());
        mvc.perform(actors.post_(requester, Map.of("declarationConfirmed", true), "/api/requests/{id}/submit", parallel))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("request.contract_change_in_progress"))
                .andExpect(jsonPath("$.params.contract").value("CT-2026-045"));
        // Before acceptance there is nothing to exchange.
        send(sec, id, "CLARIFICATION_NEEDED", "Which months?", null).andExpect(status().isNotFound());
        String session = call(actors.post_(chair, Map.of("committeeId", committee, "kind", "ORDINARY",
                "scheduledAt", Instant.now().plus(2, ChronoUnit.HOURS).toString(),
                "shortNoticeReason", "The contractor is waiting"), "/api/sessions")).get("id").asText();
        JsonNode accepted = call(actors.post_(sec, Map.of("sessionId", session, "activities", List.of("EXTENSION_REVIEW")),
                "/api/requests/{id}/schedule", id));
        String fileId = accepted.get("fileId").asText();
        assertThat(turn(requester, id)).isEqualTo("COMMITTEE");

        // ---- an extension is registered only from a request
        mvc.perform(actors.post_(sec, Map.of("committeeId", committee, "itemType", "D", "title", "Direct extension",
                        "contractId", contract), "/api/files"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("file.extension_via_request"));

        // ---- the file's extension record comes from the request, received on the day it was accepted
        JsonNode extension = call(actors.get_(sec, "/api/files/{id}/extension", fileId));
        assertThat(extension.get("fromRequest").asText()).isEqualTo(accepted.get("requestNumber").asText());
        JsonNode recorded = extension.get("request");
        assertThat(recorded.get("requestedCompletionDate").asText()).isEqualTo("2027-05-15");
        assertThat(recorded.get("groundCode").asText()).isEqualTo("UNFORESEEN_PHYSICAL_CONDITIONS");
        assertThat(recorded.get("groundDetails").asText()).isEqualTo("Rains delayed the earthworks");
        assertThat(recorded.get("requestReceivedOn").asText()).isEqualTo(Time.today().toString());
        assertThat(recorded.get("completionDateBefore").asText()).isEqualTo("2027-03-31");
        // The committee cannot change what the requester asked for; the two dates never change once recorded.
        mvc.perform(actors.put_(sec, Map.of("requestedCompletionDate", "2027-06-30", "version", recorded.get("version").asLong()),
                        "/api/files/{id}/extension", fileId))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("extension.dates_fixed"));
        mvc.perform(actors.put_(sec, Map.of("requestReceivedOn", "2026-01-01", "version", recorded.get("version").asLong()),
                        "/api/files/{id}/extension", fileId))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("extension.dates_fixed"));
        mvc.perform(actors.put_(sec, Map.of("groundCode", "FORCE_MAJEURE", "version", recorded.get("version").asLong()),
                        "/api/files/{id}/extension", fileId))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("extension.from_request"));

        // ---- no outcome before the committee has voted and issued its recommendation
        send(sec, id, "DECISION", null, null)
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("request.recommendation_not_issued"));
        // A member is not an officer; the requester cannot speak for the committee.
        send(member, id, "DOCUMENTS_NEEDED", null, null).andExpect(status().isForbidden());
        send(requester, id, "DOCUMENTS_NEEDED", null, null).andExpect(status().isForbidden());
        send(sec, id, "WHATEVER", null, null)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("request.message_kind"));

        // ---- more documents, without a vote
        call(actors.post_(chair, Map.of("kind", "DOCUMENTS_NEEDED", "message", "Attach the site rain log"),
                "/api/requests/{id}/messages", id));
        assertThat(stage(requester, id)).isEqualTo("AWAITING_REQUESTER");
        assertThat(turn(requester, id)).isEqualTo("REQUESTER_REPLY");
        send(sec, id, "CLARIFICATION_NEEDED", "And?", null).andExpect(status().isConflict());
        send(requester, id, "REPLY", "Here it is", true)
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("request.documents_required"));
        String added = actors.body(mvc.perform(upload(requester, id)).andExpect(status().isOk()).andReturn()).get("id").asText();
        send(requester, id, "REPLY", "Rain log attached", false)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("request.declaration_required"));
        send(requester, id, "REPLY", "Rain log attached", true).andExpect(status().isOk());
        assertThat(stage(requester, id)).isEqualTo("UNDER_REVIEW");
        // Once sent, the added document stays with the file.
        mvc.perform(actors.delete_(requester, "/api/requests/{id}/documents/{d}", id, added))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("request.not_editable"));
        assertThat(call(actors.get_(sec, "/api/files/{id}/request", fileId)).get("documents")).hasSize(2);

        // ---- a clarification in writing
        send(sec, id, "CLARIFICATION_NEEDED", null, null)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("request.message_required"));
        send(sec, id, "CLARIFICATION_NEEDED", "Were the works stopped by the supervising engineer?", null).andExpect(status().isOk());
        send(requester, id, "REPLY", null, null)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("request.message_required"));
        send(requester, id, "REPLY", "Yes, by site instruction 14", null).andExpect(status().isOk());

        // ---- the committee sets the new completion date, never beyond the requested one
        UUID item = Owner.jdbc().queryForObject("SELECT id FROM agenda_item WHERE file_id = ?", UUID.class, UUID.fromString(fileId));
        Map<String, Object> draft = new HashMap<>(Map.of("recommendationCode", "GRANT_EXTENSION",
                "recommendationText", "Accepted for 30 of the 45 days"));
        // Later than the requested date, or not after the current completion date: refused.
        draft.put("structuredOutcome", Map.of("approvedCompletionDate", "2027-06-30"));
        mvc.perform(actors.post_(sec, draft, "/api/agenda-items/{id}/decision", item))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("decision.extension_date_range"));
        draft.put("structuredOutcome", Map.of("approvedCompletionDate", "2027-03-31"));
        mvc.perform(actors.post_(sec, draft, "/api/agenda-items/{id}/decision", item))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("decision.extension_date_range"));
        // The earlier extension codes are no longer offered: accept or reject.
        mvc.perform(actors.post_(sec, Map.of("recommendationCode", "GRANT_PARTIAL_EXTENSION", "recommendationText", "x"),
                        "/api/agenda-items/{id}/decision", item))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("decision.invalid_code"));
        // By default, the requested date.
        draft.remove("structuredOutcome");
        JsonNode drafted = call(actors.post_(sec, draft, "/api/agenda-items/{id}/decision", item));
        assertThat(drafted.get("structuredOutcome").get("approvedCompletionDate").asText()).isEqualTo("2027-05-15");
        UUID decision = UUID.fromString(drafted.get("id").asText());
        draft.put("structuredOutcome", Map.of("approvedCompletionDate", "2027-04-30"));
        draft.put("version", drafted.get("version").asLong());
        assertThat(call(actors.put_(sec, draft, "/api/decisions/{id}", decision)).get("structuredOutcome")
                .get("approvedCompletionDate").asText()).isEqualTo("2027-04-30");
        // Voted and issued (written directly here).
        Owner.jdbc().update("UPDATE decision SET status = 'ISSUED', issued_at = now(), issued_by = ? WHERE id = ?",
                chair.userId, decision);
        JsonNode exchange = call(actors.get_(sec, "/api/requests/{id}", id)).get("exchange");
        assertThat(exchange.get("recommendationIssued").asBoolean()).isTrue();
        assertThat(exchange.get("issuedDecision").get("recommendationCode").asText()).isEqualTo("GRANT_EXTENSION");
        assertThat(exchange.get("issuedDecision").get("recommendationText").asText()).isEqualTo("Accepted for 30 of the 45 days");
        // Not the CBM's: the file goes back to the requester.
        mvc.perform(actors.post_(sec, Map.of(), "/api/decisions/{id}/submit-to-cbm", decision))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("decision.answer_requester"));
        assertThat(call(actors.get_(cbm, "/api/cbm/pending")).toString()).doesNotContain(decision.toString());
        mvc.perform(actors.post_(cbm, Map.of("response", "APPROVED"), "/api/decisions/{id}/cbm-response", decision))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("decision.answer_requester"));

        // The outcome is the issued decision: it is not chosen again by hand, and the vote is over, so no more asks.
        send(sec, id, "NOT_APPROVED", "No", null)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("request.message_kind"));
        send(sec, id, "APPROVED", null, null)
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("request.message_kind"));
        send(sec, id, "CLARIFICATION_NEEDED", "One more thing", null)
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("request.decision_issued"));
        assertThat(Owner.jdbc().queryForObject("SELECT current_completion_date::text FROM contract WHERE id = ?",
                String.class, UUID.fromString(contract))).isEqualTo("2027-03-31");
        // ---- the signed minutes of the session go with the decision; extensions have no generated layout yet
        assertThat(call(actors.get_(sec, "/api/requests/{id}", id)).get("exchange").get("canGenerateMinutes").asBoolean()).isFalse();
        mvc.perform(actors.post_(sec, Map.of(), "/api/requests/{id}/minutes/generate", id))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("minutes.generation_unsupported"));
        mvc.perform(uploadMinutes(requester, id, true)).andExpect(status().isForbidden());
        send(sec, id, "DECISION", "Please update the works schedule", null)
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("request.minutes_required"));
        mvc.perform(uploadMinutes(sec, id, false))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("request.declaration_required"));
        String first = actors.body(mvc.perform(uploadMinutes(sec, id, true)).andExpect(status().isOk()).andReturn()).get("id").asText();
        mvc.perform(uploadMinutes(chair, id, true))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("request.minutes_attached"));
        // Replaced before sending; the requester cannot open it yet.
        mvc.perform(actors.delete_(chair, "/api/requests/{id}/minutes/{m}", id, first)).andExpect(status().isNoContent());
        String signed = actors.body(mvc.perform(uploadMinutes(chair, id, true)).andExpect(status().isOk()).andReturn()).get("id").asText();
        assertThat(call(actors.get_(sec, "/api/requests/{id}", id)).get("exchange").get("pendingMinutes").get("id").asText())
                .isEqualTo(signed);
        assertThat(call(actors.get_(requester, "/api/requests/{id}", id)).get("exchange").get("pendingMinutes").isNull()).isTrue();
        mvc.perform(actors.get_(requester, "/api/requests/{id}/minutes/{m}", id, signed)).andExpect(status().isNotFound());
        send(sec, id, "DECISION", "Please update the works schedule", null).andExpect(status().isOk());
        // Sent: fixed, and now the requester's to read.
        mvc.perform(actors.get_(requester, "/api/requests/{id}/minutes/{m}", id, signed)).andExpect(status().isOk());
        // On the file page too, for anyone who may read the file (a member as well).
        JsonNode onFile = call(actors.get_(member, "/api/files/{id}/request", fileId)).get("signedMinutes");
        assertThat(onFile).hasSize(1);
        assertThat(onFile.get(0).get("id").asText()).isEqualTo(signed);
        assertThat(onFile.get(0).get("sentAt").isNull()).isFalse();
        mvc.perform(actors.get_(member, "/api/files/{f}/signed-minutes/{m}", fileId, signed)).andExpect(status().isOk());
        UUID decidedIn = Owner.jdbc().queryForObject("SELECT session_id FROM decision WHERE id = ?", UUID.class, decision);
        JsonNode onSession = call(actors.get_(member, "/api/sessions/{id}", decidedIn)).get("signedMinutes");
        assertThat(onSession).hasSize(1);
        assertThat(onSession.get(0).get("id").asText()).isEqualTo(signed);
        mvc.perform(actors.get_(member, "/api/files/{f}/signed-minutes/{m}", fileId, first)).andExpect(status().isNotFound());
        mvc.perform(actors.delete_(sec, "/api/requests/{id}/minutes/{m}", id, signed))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("request.minutes_not_now"));
        assertThat(stage(requester, id)).isEqualTo("SENT_TO_REQUESTER");
        // Sending the outcome makes the extension take effect: the committee's date, not the requested one.
        assertThat(Owner.jdbc().queryForObject("SELECT current_completion_date::text FROM contract WHERE id = ?",
                String.class, UUID.fromString(contract))).isEqualTo("2027-04-30");
        assertThat(Owner.jdbc().queryForObject("SELECT status FROM extension_request WHERE file_id = ?",
                String.class, UUID.fromString(fileId))).isEqualTo("APPROVED");
        assertThat(Owner.jdbc().queryForObject("SELECT count(*) FROM notification WHERE user_id = ? AND kind = 'REQUEST_OUTCOME_DECISION'",
                Integer.class, requester.userId)).isEqualTo(1);

        // ---- the requester asks, an officer answers, the requester accepts
        send(sec, id, "ANSWER", "Nothing was asked", null).andExpect(status().isConflict());
        send(requester, id, "QUESTION", "Does the new date include the rainy weeks?", null).andExpect(status().isOk());
        assertThat(turn(sec, id)).isEqualTo("OFFICER_ANSWER");
        send(requester, id, "ACCEPTED", null, null).andExpect(status().isConflict());
        send(sec, id, "ANSWER", "Yes: completion moves to the end of March", null).andExpect(status().isOk());
        send(requester, id, "ACCEPTED", null, null).andExpect(status().isOk());
        JsonNode done = call(actors.get_(requester, "/api/requests/{id}", id));
        assertThat(done.get("file").get("stage").asText()).isEqualTo("CLOSED");
        assertThat(done.get("exchange").get("state").asText()).isEqualTo("DONE");
        assertThat(done.get("messages")).hasSize(8);
        assertThat(done.get("messages").get(0).get("fromRequester").asBoolean()).isFalse();
        JsonNode sent = done.get("messages").get(4);
        assertThat(sent.get("kind").asText()).isEqualTo("DECISION");
        assertThat(sent.get("decision").get("recommendationCode").asText()).isEqualTo("GRANT_EXTENSION");
        assertThat(sent.has("decisionId")).isFalse();
        assertThat(sent.get("minutes").get("fileName").asText()).isEqualTo("signed-minutes.pdf");
        send(requester, id, "QUESTION", "One more", null).andExpect(status().isConflict());
        JsonNode row = null;
        for (JsonNode x : call(actors.get_(requester, "/api/requests/mine"))) {
            if (id.equals(x.get("id").asText())) row = x;
        }
        assertThat(row.get("lastMessageKind").asText()).isEqualTo("ACCEPTED");
    }
}
