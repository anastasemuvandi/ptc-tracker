package rw.gov.ptc.decision;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;
import rw.gov.ptc.auth.api.IdentityAdmin;
import rw.gov.ptc.auth.api.InstitutionRole;
import rw.gov.ptc.auth.internal.TestActors.Actor;
import rw.gov.ptc.auth.internal.TestActors;
import rw.gov.ptc.decision.entity.Decision;
import rw.gov.ptc.decision.repository.DecisionRepository;
import rw.gov.ptc.common.Time;
import rw.gov.ptc.support.IntegrationTest;
import rw.gov.ptc.support.TestBeans;
import rw.gov.ptc.tenancy.TenantContext;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end committee work: files, agenda scope, attendance and quorum,
 * conflict-of-interest declarations, voting with dissent and step-up,
 * issue, and the CBM's response — plus cross-tenant isolation over HTTP.
 */
@AutoConfigureMockMvc
class SessionDecisionFlowTest extends IntegrationTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper json;
    @Autowired
    IdentityAdmin identity;
    @Autowired
    TestBeans.CapturingMailer mailer;
    @Autowired
    DecisionRepository decisions;
    @Autowired
    TransactionTemplate tx;

    TestActors actors;

    private JsonNode ok(MvcResult r) throws Exception {
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(200);
        return actors.body(r);
    }

    private JsonNode call(org.springframework.test.web.servlet.RequestBuilder b) throws Exception {
        return ok(mvc.perform(b).andReturn());
    }

    @Test
    void fullCommitteeFlow() throws Exception {
        actors = new TestActors(mvc, json, identity, mailer);
        UUID inst = TestActors.newInstitution("SD");
        Actor cbm = actors.login(actors.user(inst, Set.of(InstitutionRole.CBM), false, null));

        // ---- constitution (before members sign in: appointment bumps tokens)
        UUID committee = UUID.fromString(call(actors.post_(cbm, actors.committee(cbm, "PTC A", Time.today()),
                "/api/committees")).get("id").asText());
        Actor chair = actors.user(inst, Set.of(), false, null);
        Actor vice = actors.user(inst, Set.of(), false, null);
        Actor sec = actors.user(inst, Set.of(), true, null);
        Actor m1 = actors.user(inst, Set.of(), false, null);
        Actor m2 = actors.user(inst, Set.of(), false, null);
        Map<Actor, String> roles = new java.util.LinkedHashMap<>();
        roles.put(chair, "CHAIRPERSON");
        roles.put(vice, "VICE_CHAIRPERSON");
        roles.put(sec, "SECRETARY");
        roles.put(m1, "MEMBER");
        roles.put(m2, "MEMBER");
        Map<Actor, String> membership = new HashMap<>();
        for (var e : roles.entrySet()) {
            JsonNode res = call(actors.post_(cbm, Map.of("appointmentRef", "PTC/APPT/2026/01", "userId", e.getKey().userId, "role", e.getValue()),
                    "/api/committees/{id}/members", committee));
            membership.put(e.getKey(), res.get("membership").get("id").asText());
        }
        for (Actor a : roles.keySet()) {
            actors.login(a);
        }
        // Officer work is the Chairperson's; here they hand it to the Secretary.
        actors.delegate(chair, committee, sec);

        // ---- the CBM keeps the register of financing agencies
        mvc.perform(actors.post_(sec, Map.of("code", "AFD", "name", "Agence Française de Développement"), "/api/financing-agencies"))
                .andExpect(status().isForbidden());
        mvc.perform(actors.post_(cbm, Map.of("code", "A F D", "name", "AFD"), "/api/financing-agencies"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("financing_agency.invalid_code"));
        call(actors.post_(cbm, Map.of("code", "afd", "name", "Agence Française de Développement"), "/api/financing-agencies"));
        mvc.perform(actors.post_(cbm, Map.of("code", "AFD", "name", "Again"), "/api/financing-agencies"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("financing_agency.duplicate"));
        String kfw = call(actors.post_(cbm, Map.of("code", "KFW", "name", "KfW"), "/api/financing-agencies")).get("id").asText();
        String eu = call(actors.post_(cbm, Map.of("code", "EU", "name", "European Union"), "/api/financing-agencies")).get("id").asText();
        call(actors.put_(cbm, Map.of("active", false), "/api/financing-agencies/{id}", eu));
        mvc.perform(actors.put_(cbm, Map.of("code", "EUR"), "/api/financing-agencies/{id}", eu))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("financing_agency.code_fixed"));
        call(actors.put_(cbm, Map.of("name", "KfW Development Bank"), "/api/financing-agencies/{id}", kfw));
        assertThat(call(actors.get_(sec, "/api/financing-agencies")).toString()).contains("KfW Development Bank");

        // ---- consultants register the contracts of their own financing agency; the CBM no longer does
        Map<String, Object> road = Map.of("contractRef", "CT-2026-001", "title", "Road works",
                "procurementType", "WORKS", "currency", "RWF", "originalValue", "1000000000.00",
                "originalCompletionDate", "2027-06-30");
        mvc.perform(actors.post_(cbm, road, "/api/contracts")).andExpect(status().isForbidden());
        mvc.perform(actors.post_(sec, road, "/api/contracts")).andExpect(status().isForbidden());
        Actor consultant = actors.user(inst, Set.of(InstitutionRole.REQUESTER), false, null);
        Actor otherAgency = actors.user(inst, Set.of(InstitutionRole.REQUESTER), false, null);
        actors.login(consultant);
        actors.login(otherAgency);
        // Before the CBM sets their agency, a consultant cannot register contracts.
        call(actors.put_(cbm, Map.of("category", "LONG_TERM", "position", "PROJECT_MANAGER"),
                "/api/users/{id}/requester-access", consultant.userId));
        mvc.perform(actors.post_(consultant, road, "/api/contracts"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("contract.no_financing_agency"));
        // Only an active agency of the register.
        mvc.perform(actors.put_(cbm, Map.of("category", "LONG_TERM", "financingAgency", "EU"),
                        "/api/users/{id}/requester-access", consultant.userId))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("contract.invalid_financing_agency"));
        call(actors.put_(cbm, Map.of("category", "LONG_TERM", "financingAgency", "kfw"),
                "/api/users/{id}/requester-access", consultant.userId));
        call(actors.put_(cbm, Map.of("category", "LONG_TERM", "position", "PROCUREMENT_SPECIALIST", "financingAgency", "AFD"),
                "/api/users/{id}/requester-access", otherAgency.userId));
        // The agency is the consultant's own, whatever the body says.
        String contract = call(actors.post_(consultant, road, "/api/contracts")).get("id").asText();
        assertThat(call(actors.get_(cbm, "/api/contracts/{id}", contract)).get("financingAgency").asText()).isEqualTo("KFW");
        // Another agency's consultant neither sees nor edits it; the CBM and officers read it.
        assertThat(call(actors.get_(otherAgency, "/api/contracts"))).isEmpty();
        mvc.perform(actors.get_(otherAgency, "/api/contracts/{id}", contract)).andExpect(status().isNotFound());
        mvc.perform(actors.put_(otherAgency, Map.of("perfSecurityRef", "x"), "/api/contracts/{id}", contract))
                .andExpect(status().isNotFound());
        assertThat(call(actors.get_(consultant, "/api/contracts"))).hasSize(1);
        assertThat(call(actors.get_(sec, "/api/contracts"))).hasSize(1);
        Map<String, Object> edit = Map.of("perfSecurityRef", "PS-2026-001");
        mvc.perform(actors.put_(cbm, edit, "/api/contracts/{id}", contract)).andExpect(status().isForbidden());
        call(actors.put_(consultant, edit, "/api/contracts/{id}", contract));
        JsonNode agencies = call(actors.get_(cbm, "/api/financing-agencies"));
        for (JsonNode a : agencies) {
            assertThat(a.get("contractCount").asInt()).isEqualTo("KFW".equals(a.get("code").asText()) ? 1 : 0);
        }
        // Files are registered by the committee's officers, not by the CBM.
        mvc.perform(actors.post_(cbm, Map.of("committeeId", committee, "itemType", "B", "title", "Tender document"), "/api/files"))
                .andExpect(status().isForbidden());
        mvc.perform(actors.post_(sec, Map.of("committeeId", committee, "itemType", "C", "title", "Addendum 1"), "/api/files"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("file.contract_required"));
        mvc.perform(actors.post_(sec, Map.of("committeeId", committee, "itemType", "B", "title", "Tender document",
                        "contractId", contract), "/api/files"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("file.contract_not_allowed"));
        JsonNode fileC = call(actors.post_(sec, Map.of("committeeId", committee, "itemType", "C", "title", "Addendum 1",
                "contractId", contract), "/api/files"));
        assertThat(fileC.get("fileNumber").asText()).matches("F-\\d{4}/\\d{4}");
        assertThat(fileC.get("targetDate").isNull()).isFalse();
        JsonNode fileB = call(actors.post_(sec, Map.of("committeeId", committee, "itemType", "B",
                "title", "Tender document for school construction", "tenderRef", "T-2026-77"), "/api/files"));
        String fileBId = fileB.get("id").asText();

        // ---- session scheduling: CBM cannot; short notice needs a reason
        Instant soon = Instant.now().plus(2, ChronoUnit.HOURS);
        mvc.perform(actors.post_(cbm, Map.of("committeeId", committee, "kind", "ORDINARY", "scheduledAt", soon.toString()),
                "/api/sessions")).andExpect(status().isForbidden());
        mvc.perform(actors.post_(chair, Map.of("committeeId", committee, "kind", "ORDINARY", "scheduledAt", soon.toString()),
                "/api/sessions")).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("session.short_notice_reason_required"));
        JsonNode session = call(actors.post_(chair, Map.of("committeeId", committee, "kind", "ORDINARY",
                "scheduledAt", soon.toString(), "shortNoticeReason", "Bid validity expires next week"), "/api/sessions"));
        String sessionId = session.get("id").asText();
        assertThat(session.get("shortNotice").asBoolean()).isTrue();
        assertThat(session.get("sessionNumber").asText()).matches("PTCA \\d{4}/\\d{3}");

        // ---- agenda scope is enforced
        mvc.perform(actors.post_(chair, Map.of("fileId", fileBId, "itemType", "A"), "/api/sessions/{id}/agenda", sessionId))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("agenda.type_mismatch"));
        mvc.perform(actors.post_(chair, Map.of("itemType", "I", "adminNote", "Budget discussion"), "/api/sessions/{id}/agenda", sessionId))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("agenda.out_of_scope"));
        mvc.perform(actors.post_(chair, Map.of("itemType", "Z", "adminNote", "Any other business"), "/api/sessions/{id}/agenda", sessionId))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("agenda.out_of_scope"));
        mvc.perform(actors.post_(m1, Map.of("fileId", fileBId, "itemType", "B"), "/api/sessions/{id}/agenda", sessionId))
                .andExpect(status().isForbidden());
        call(actors.post_(chair, Map.of("itemType", "I", "adminKind", "ADOPT_MINUTES"), "/api/sessions/{id}/agenda", sessionId));
        String item = call(actors.post_(chair, Map.of("fileId", fileBId, "itemType", "B"), "/api/sessions/{id}/agenda", sessionId))
                .get("id").asText();
        assertThat(call(actors.get_(sec, "/api/files/{id}", fileBId)).get("file").get("stage").asText()).isEqualTo("SCHEDULED");

        // ---- apology and attendance; quorum against committee size 5 (3/5 → 3)
        call(actors.post_(vice, Map.of("kind", "ON_LEAVE", "reason", "Annual leave"), "/api/sessions/{id}/apologies", sessionId));
        // Members check themselves in, and only once the session has started.
        mvc.perform(actors.post_(m1, Map.of("clientRecordedAt", Instant.now().toString()), "/api/sessions/{id}/check-in", sessionId))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("attendance.check_in_not_open"));
        call(actors.post_(sec, Map.of("status", "IN_PROGRESS", "reason", "Members available early"), "/api/sessions/{id}/status", sessionId));
        mvc.perform(actors.post_(cbm, Map.of("clientRecordedAt", Instant.now().toString()), "/api/sessions/{id}/check-in", sessionId))
                .andExpect(status().isForbidden());
        // Officers record absences only, never someone else's presence.
        mvc.perform(actors.put_(chair, Map.of("status", "PRESENT", "clientRecordedAt", Instant.now().toString()),
                        "/api/sessions/{id}/attendance/{m}", sessionId, membership.get(m1)))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("attendance.present_by_check_in"));
        // Opening the session presumes everyone present, except the vice-chair who apologised.
        JsonNode q = call(actors.get_(m1, "/api/sessions/{id}", sessionId)).get("quorum");
        assertThat(q.get("present").asInt()).isEqualTo(4);
        assertThat(q.get("met").asBoolean()).isTrue();
        // Officers record the absences.
        q = call(actors.put_(chair, Map.of("status", "ABSENT_UNJUSTIFIED", "clientRecordedAt", Instant.now().toString()),
                "/api/sessions/{id}/attendance/{m}", sessionId, membership.get(m1))).get("quorum");
        assertThat(q.get("exactlyAtQuorum").asBoolean()).isTrue();
        q = call(actors.put_(sec, Map.of("status", "ABSENT_WITH_PERMISSION", "clientRecordedAt", Instant.now().toString()),
                "/api/sessions/{id}/attendance/{m}", sessionId, membership.get(m2))).get("quorum");
        assertThat(q.get("met").asBoolean()).isFalse();
        assertThat(q.get("needed").asInt()).isEqualTo(1);
        // A member marked absent who is in the room checks back in.
        q = call(actors.post_(m1, Map.of("clientRecordedAt", Instant.now().toString()),
                "/api/sessions/{id}/check-in", sessionId)).get("quorum");
        assertThat(q.get("met").asBoolean()).isTrue();
        assertThat(q.get("exactlyAtQuorum").asBoolean()).isTrue();
        JsonNode m2Mark = call(actors.post_(m2, Map.of("clientRecordedAt", Instant.now().toString()),
                "/api/sessions/{id}/check-in", sessionId));
        assertThat(m2Mark.get("attendance").get("status").asText()).isEqualTo("PRESENT");
        assertThat(m2Mark.get("quorum").get("present").asInt()).isEqualTo(4);
        assertThat(m2Mark.get("quorum").get("exactlyAtQuorum").asBoolean()).isFalse();

        // Stale offline mark (captured earlier, based on an old version) is refused.
        mvc.perform(actors.put_(sec, Map.of("status", "ABSENT_UNJUSTIFIED", "baseVersion", -1,
                        "clientRecordedAt", Instant.now().minus(10, ChronoUnit.MINUTES).toString()),
                        "/api/sessions/{id}/attendance/{m}", sessionId, membership.get(m2)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("attendance.conflict"))
                .andExpect(jsonPath("$.params.server.status").value("PRESENT"));

        JsonNode view = call(actors.get_(m1, "/api/sessions/{id}", sessionId));
        JsonNode viceRow = null;
        for (JsonNode m : view.get("members")) {
            if (m.get("userId").asText().equals(vice.userId.toString())) viceRow = m;
        }
        assertThat(viceRow.get("attendance").get("status").asText()).isEqualTo("ON_LEAVE");
        assertThat(viceRow.get("apology").get("timely").asBoolean()).isTrue();
        assertThat(viceRow.get("unnotifiedAbsence").asBoolean()).isFalse();

        // ---- draft recommendation; type I items cannot carry one
        String adminItem = view.get("agenda").get(0).get("id").asText();
        mvc.perform(actors.post_(sec, Map.of("recommendationCode", "AS_SUBMITTED", "recommendationText", "x"),
                "/api/agenda-items/{id}/decision", adminItem)).andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.code").value("decision.not_applicable"));
        mvc.perform(actors.post_(sec, Map.of("recommendationCode", "AWARD", "recommendationText", "x"),
                "/api/agenda-items/{id}/decision", item)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("decision.invalid_code"));
        JsonNode decision = call(actors.post_(sec, Map.of("recommendationCode", "WITH_CHANGES",
                "recommendationText", "Recommend publication once brand names are replaced with 'or equivalent'."),
                "/api/agenda-items/{id}/decision", item));
        String decisionId = decision.get("id").asText();
        assertThat(decision.get("configSnapshot").get("values").get("voting.rule")).isNotNull();

        // ---- conflict of interest: none by default; a member with one declares it, with step-up
        Map<String, Object> interest = Map.of("hasInterest", true, "interestKind", "INDIRECT",
                "details", "Spouse employed by a likely bidder");
        mvc.perform(actors.post_(m2, interest, "/api/agenda-items/{id}/declarations", item))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("auth.step_up_required"));
        JsonNode before = call(actors.get_(sec, "/api/agenda-items/{id}/declarations", item));
        assertThat(before.get("presumedNone").size()).isEqualTo(4);
        assertThat(before.get("summary").get("noInterest").asInt()).isEqualTo(4);
        for (Actor a : List.of(chair, sec, m1, m2)) {
            actors.stepUp(a);
        }
        call(actors.post_(m2, Map.of("hasInterest", true, "interestKind", "INDIRECT",
                "details", "Spouse employed by a likely bidder"), "/api/agenda-items/{id}/declarations", item));

        // ---- who sees what: officers everything, members no one else's details, the CBM counts only
        JsonNode full = call(actors.get_(sec, "/api/agenda-items/{id}/declarations", item));
        assertThat(full.get("view").asText()).isEqualTo("FULL");
        assertThat(full.toString()).contains("Spouse employed by a likely bidder");
        JsonNode asMember = call(actors.get_(m1, "/api/agenda-items/{id}/declarations", item));
        assertThat(asMember.get("view").asText()).isEqualTo("MEMBER");
        assertThat(asMember.get("declarations").size()).isEqualTo(1);
        assertThat(asMember.get("presumedNone").size()).isEqualTo(3);
        assertThat(asMember.toString()).doesNotContain("Spouse employed");
        assertThat(call(actors.get_(m2, "/api/agenda-items/{id}/declarations", item)).toString()).contains("Spouse employed");
        JsonNode asCbm = call(actors.get_(cbm, "/api/agenda-items/{id}/declarations", item));
        assertThat(asCbm.get("view").asText()).isEqualTo("SUMMARY");
        assertThat(asCbm.get("declarations").size()).isZero();
        assertThat(asCbm.get("presumedNone").size()).isZero();
        assertThat(asCbm.get("summary").get("declared").asInt()).isEqualTo(1);
        assertThat(asCbm.get("summary").get("noInterest").asInt()).isEqualTo(3);
        assertThat(asCbm.get("summary").get("withInterest").asInt()).isEqualTo(1);
        assertThat(asCbm.toString()).doesNotContain("Spouse employed");
        mvc.perform(actors.get_(cbm, "/api/declarations/export").param("sessionId", sessionId))
                .andExpect(status().isForbidden());

        // ---- threshold: 4 present, 1 excluded → 3 eligible, 3/5 of 3 → 2 required
        JsonNode opened = call(actors.post_(chair, Map.of(), "/api/decisions/{id}/open-voting", decisionId));
        assertThat(opened.get("presentCount").asInt()).isEqualTo(4);
        assertThat(opened.get("eligibleVoters").asInt()).isEqualTo(3);
        assertThat(opened.get("requiredVotes").asInt()).isEqualTo(2);

        mvc.perform(actors.post_(m2, Map.of("choice", "FOR"), "/api/decisions/{id}/votes", decisionId))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("vote.not_eligible"));
        mvc.perform(actors.post_(m1, Map.of("choice", "AGAINST"), "/api/decisions/{id}/votes", decisionId))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("vote.dissent_reason_required"));
        call(actors.post_(m1, Map.of("choice", "AGAINST", "dissentReason", "Qualification criteria remain disproportionate"),
                "/api/decisions/{id}/votes", decisionId));
        mvc.perform(actors.post_(m1, Map.of("choice", "FOR"), "/api/decisions/{id}/votes", decisionId))
                .andExpect(status().isConflict());
        assertThat(opened.get("votingClosesAt").isNull()).isFalse();
        // The vote runs for its period: it cannot be closed early while members still have to vote.
        mvc.perform(actors.post_(chair, Map.of(), "/api/decisions/{id}/close-voting", decisionId))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("vote.period_running"));
        call(actors.post_(chair, Map.of("choice", "FOR"), "/api/decisions/{id}/votes", decisionId));
        call(actors.post_(sec, Map.of("choice", "FOR"), "/api/decisions/{id}/votes", decisionId));

        // Every eligible member has voted: the vote closed by itself.
        mvc.perform(actors.post_(sec, Map.of(), "/api/decisions/{id}/close-voting", decisionId))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("vote.not_open"));
        JsonNode closed = call(actors.get_(sec, "/api/agenda-items/{id}/decision", item)).get("decision");
        assertThat(closed.get("status").asText()).isEqualTo("ADOPTED");
        assertThat(closed.get("votesFor").asInt()).isEqualTo(2);
        assertThat(closed.get("votesAgainst").asInt()).isEqualTo(1);

        // ---- who sees the votes: officers everything; other members and the CBM the tally only
        JsonNode officerView = call(actors.get_(chair, "/api/agenda-items/{id}/decision", item));
        assertThat(officerView.get("view").asText()).isEqualTo("FULL");
        assertThat(officerView.get("votes").size()).isEqualTo(3);
        assertThat(officerView.toString()).contains("Qualification criteria remain disproportionate");
        JsonNode memberView = call(actors.get_(m2, "/api/agenda-items/{id}/decision", item));
        assertThat(memberView.get("view").asText()).isEqualTo("SUMMARY");
        assertThat(memberView.get("votes").size()).isZero();
        assertThat(memberView.get("decision").get("votesAgainst").asInt()).isEqualTo(1);
        // A member still sees their own vote and reason.
        assertThat(call(actors.get_(m1, "/api/agenda-items/{id}/decision", item)).get("myVote").toString())
                .contains("Qualification criteria remain disproportionate");
        JsonNode cbmView = call(actors.get_(cbm, "/api/agenda-items/{id}/decision", item));
        assertThat(cbmView.get("view").asText()).isEqualTo("SUMMARY");
        assertThat(cbmView.get("votes").size()).isZero();
        assertThat(cbmView.get("decision").get("votesFor").asInt()).isEqualTo(2);
        assertThat(cbmView.get("decision").get("votesAgainst").asInt()).isEqualTo(1);
        assertThat(cbmView.toString()).doesNotContain("Qualification criteria").doesNotContain("full_name").doesNotContain("fullName");

        // A member may not issue; the Secretary may, as the Chairperson does.
        mvc.perform(actors.post_(m1, Map.of(), "/api/decisions/{id}/issue", decisionId)).andExpect(status().isForbidden());
        call(actors.post_(sec, Map.of(), "/api/decisions/{id}/issue", decisionId));
        assertThat(call(actors.get_(sec, "/api/files/{id}", fileBId)).get("file").get("stage").asText())
                .isEqualTo("RECOMMENDATION_ISSUED");

        // Dissent is visible to the officers on the decision record.
        JsonNode forItem = call(actors.get_(sec, "/api/agenda-items/{id}/decision", item));
        assertThat(forItem.get("votes").toString()).contains("Qualification criteria remain disproportionate");

        // ---- CBM response is a separate act
        JsonNode pending = call(actors.get_(cbm, "/api/cbm/pending"));
        assertThat(pending.toString()).contains(fileB.get("fileNumber").asText());
        mvc.perform(actors.post_(cbm, Map.of("response", "RETURNED_FOR_CORRECTION"), "/api/decisions/{id}/cbm-response", decisionId))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("cbm.reasons_required"));
        call(actors.post_(cbm, Map.of("response", "RETURNED_FOR_CORRECTION", "reasons", "Timeline section incomplete"),
                "/api/decisions/{id}/cbm-response", decisionId));
        assertThat(call(actors.get_(sec, "/api/files/{id}", fileBId)).get("file").get("stage").asText())
                .isEqualTo("RETURNED_FOR_CORRECTION");
        assertThat(call(actors.get_(sec, "/api/decisions/{id}", decisionId)).get("status").asText()).isEqualTo("ISSUED");

        // ---- COI export uses business numbers only
        MvcResult csv = mvc.perform(actors.get_(chair, "/api/declarations/export").param("sessionId", sessionId)).andReturn();
        String text = csv.getResponse().getContentAsString();
        assertThat(text).contains(fileB.get("fileNumber").asText()).doesNotContain(fileBId);

        // ---- optimistic locking on decision records
        UUID did = UUID.fromString(decisionId);
        TenantContext.runAs(new TenantContext.Scope(inst, chair.userId, false), () -> {
            Decision stale = tx.execute(s -> decisions.findById(did).orElseThrow());
            tx.executeWithoutResult(s -> {
                Decision fresh = decisions.findById(did).orElseThrow();
                fresh.recommendationText = fresh.recommendationText + " ";
                decisions.saveAndFlush(fresh);
            });
            stale.recommendationText = "overwrite";
            assertThatThrownBy(() -> tx.executeWithoutResult(s -> decisions.saveAndFlush(stale)))
                    .isInstanceOf(ObjectOptimisticLockingFailureException.class);
        });

        // ---- another institution sees nothing of this one
        UUID other = TestActors.newInstitution("OT");
        Actor outsider = actors.login(actors.user(other, Set.of(InstitutionRole.READ_ONLY), false, null));
        mvc.perform(actors.get_(outsider, "/api/committees/{id}", committee)).andExpect(status().isNotFound());
        mvc.perform(actors.get_(outsider, "/api/files/{id}", fileBId)).andExpect(status().isNotFound());
        mvc.perform(actors.get_(outsider, "/api/sessions/{id}", sessionId)).andExpect(status().isNotFound());
        mvc.perform(actors.get_(outsider, "/api/decisions/{id}", decisionId)).andExpect(status().isNotFound());
        assertThat(call(actors.get_(outsider, "/api/files"))).isEmpty();
    }
}
