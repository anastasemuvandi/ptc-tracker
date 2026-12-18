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
import rw.gov.ptc.auth.api.IdentityAdmin;
import rw.gov.ptc.auth.api.InstitutionRole;
import rw.gov.ptc.auth.internal.TestActors;
import rw.gov.ptc.auth.internal.TestActors.Actor;
import rw.gov.ptc.common.Ids;
import rw.gov.ptc.common.Time;
import rw.gov.ptc.institution.service.RequesterAccessService;
import rw.gov.ptc.support.IntegrationTest;
import rw.gov.ptc.support.Owner;
import rw.gov.ptc.support.TestBeans;
import rw.gov.ptc.tenancy.TenantContext;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Requesters onboarded by the administrator submit requests with documents; officers accept or return them. */
@AutoConfigureMockMvc
class RequestFlowTest extends IntegrationTest {

    private static final byte[] PDF = "%PDF-1.4\n% supporting memo\n".getBytes(StandardCharsets.US_ASCII);

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper json;
    @Autowired
    IdentityAdmin identity;
    @Autowired
    TestBeans.CapturingMailer mailer;
    @Autowired
    RequesterAccessService requesterAccess;

    TestActors actors;

    private JsonNode call(RequestBuilder b) throws Exception {
        MvcResult r = mvc.perform(b).andReturn();
        assertThat(r.getResponse().getStatus()).as(r.getResponse().getContentAsString()).isEqualTo(200);
        return actors.body(r);
    }

    private RequestBuilder upload(Actor a, String requestId, String name, String type, byte[] content) {
        return multipart("/api/requests/{id}/documents", requestId)
                .file(new MockMultipartFile("file", name, type, content))
                .header("Authorization", "Bearer " + a.token).header("Idempotency-Key", Ids.newId().toString());
    }

    @Test
    void requesterSubmitsAndOfficersDecide() throws Exception {
        actors = new TestActors(mvc, json, identity, mailer);
        UUID inst = TestActors.newInstitution("RQ");
        Actor admin = actors.login(actors.user(inst, Set.of(InstitutionRole.INSTITUTION_ADMIN), false, null));
        Actor cbm = actors.login(actors.user(inst, Set.of(InstitutionRole.CBM), false, null));
        UUID committee = UUID.fromString(call(actors.post_(cbm, actors.committee(cbm, "PTC A", Time.today()),
                "/api/committees")).get("id").asText());
        Actor chair = actors.user(inst, Set.of(), false, null);
        Actor sec = actors.user(inst, Set.of(), true, null);
        call(actors.post_(cbm, Map.of("appointmentRef", "PTC/APPT/2026/01", "userId", chair.userId, "role", "CHAIRPERSON"), "/api/committees/{id}/members", committee));
        call(actors.post_(cbm, Map.of("appointmentRef", "PTC/APPT/2026/01", "userId", sec.userId, "role", "SECRETARY"), "/api/committees/{id}/members", committee));
        actors.login(chair);
        actors.login(sec);
        // The Chairperson hands officer work to the Secretary.
        actors.delegate(chair, committee, sec);
        // A second committee, whose officers see nothing addressed to the first.
        UUID committeeB = UUID.fromString(call(actors.post_(cbm, actors.committee(cbm, "PTC B", Time.today()),
                "/api/committees")).get("id").asText());
        Actor chairB = actors.user(inst, Set.of(), false, null);
        call(actors.post_(cbm, Map.of("appointmentRef", "PTC/APPT/2026/01", "userId", chairB.userId, "role", "CHAIRPERSON"), "/api/committees/{id}/members", committeeB));
        actors.login(chairB);

        // ---- the consultants who send requests are the CBM's to register, not the administrator's
        call(actors.post_(cbm, Map.of("code", "EU", "name", "European Union"), "/api/financing-agencies"));
        mvc.perform(actors.post_(admin, Map.of("email", "req.a@example.rw", "fullName", "Contract Manager", "locale", "en",
                        "roles", List.of("REQUESTER"), "requesterCategory", "LONG_TERM", "requesterPosition", "PROJECT_MANAGER"), "/api/users"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("user.requesters_cbm_only"));
        // They need short- or long-term access, and a position.
        mvc.perform(actors.post_(cbm, Map.of("email", "req.a@example.rw", "fullName", "Contract Manager", "locale", "en",
                        "roles", List.of("REQUESTER")), "/api/users"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("user.requester_category_required"));
        mvc.perform(actors.post_(cbm, Map.of("email", "req.a@example.rw", "fullName", "Contract Manager", "locale", "en",
                        "roles", List.of("REQUESTER"), "requesterCategory", "SHORT_TERM"), "/api/users"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("user.access_until_required"));
        mvc.perform(actors.post_(cbm, Map.of("email", "req.a@example.rw", "fullName", "Contract Manager", "locale", "en",
                        "roles", List.of("REQUESTER"), "requesterCategory", "LONG_TERM"), "/api/users"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("user.requester_position_required"));
        // ---- the CBM registers consultants, and nothing else
        mvc.perform(actors.post_(cbm, Map.of("email", "aud@example.rw", "fullName", "Auditor", "locale", "en",
                        "roles", List.of("READ_ONLY")), "/api/users"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("user.cbm_requesters_only"));
        mvc.perform(actors.post_(cbm, Map.of("email", "req.b@example.rw", "fullName", "Engineer", "locale", "en",
                        "roles", List.of("REQUESTER", "CBM"), "requesterCategory", "LONG_TERM"), "/api/users"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("user.cbm_requesters_only"));
        mvc.perform(actors.post_(cbm, Map.of("email", "req.b@example.rw", "fullName", "Engineer", "locale", "en",
                        "roles", List.of("REQUESTER"), "requesterCategory", "SHORT_TERM",
                        "accessFrom", Time.today().plusDays(10).toString(), "accessUntil", Time.today().plusDays(5).toString(),
                        "requesterPosition", "PROCUREMENT_SPECIALIST"),
                        "/api/users"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("user.access_until_before_from"));
        String byCbm = call(actors.post_(cbm, Map.of("email", "req.b@example.rw", "fullName", "Engineer", "locale", "en",
                "roles", List.of("REQUESTER"), "requesterCategory", "SHORT_TERM",
                "accessFrom", Time.today().plusDays(2).toString(), "accessUntil", Time.today().plusDays(20).toString(),
                "requesterPosition", "PROCUREMENT_SPECIALIST", "requesterAgency", "EU"),
                "/api/users")).get("id").asText();
        assertThat(mailer.token("req.b@example.rw")).isNotBlank();
        mvc.perform(actors.post_(cbm, null, "/api/users/{id}/resend-invitation", byCbm)).andExpect(status().isNoContent());
        mvc.perform(actors.post_(cbm, null, "/api/users/{id}/resend-invitation", chair.userId))
                .andExpect(status().isForbidden());
        Map<String, Object> invite = new java.util.HashMap<>(Map.of("email", "req.a@example.rw", "fullName", "Contract Manager",
                "locale", "en", "roles", List.of("REQUESTER"), "requesterCategory", "SHORT_TERM",
                "accessUntil", Time.today().plusDays(30).toString(), "requesterPosition", "PROJECT_MANAGER"));
        // A consultant belongs to a financing agency of the CBM's register.
        mvc.perform(actors.post_(cbm, invite, "/api/users"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("user.requester_agency_required"));
        invite.put("requesterAgency", "EU");
        String invited = call(actors.post_(cbm, invite, "/api/users")).get("id").asText();
        assertThat(mailer.token("req.a@example.rw")).isNotBlank();
        JsonNode row = null;
        for (JsonNode u : call(actors.get_(admin, "/api/users"))) {
            if (invited.equals(u.get("id").asText())) row = u;
        }
        assertThat(row.get("requesterCategory").asText()).isEqualTo("SHORT_TERM");
        assertThat(row.get("requesterPosition").asText()).isEqualTo("PROJECT_MANAGER");
        assertThat(row.get("financingAgency").asText()).isEqualTo("EU");
        // An agency run by employees (Government of Rwanda) takes Procurement Officers and Specialists only.
        String gov = call(actors.post_(cbm, Map.of("code", "GOVRWANDA", "name", "Government of Rwanda", "employeesOnly", true),
                "/api/financing-agencies")).get("id").asText();
        Map<String, Object> employee = new java.util.HashMap<>(Map.of("email", "req.c@example.rw", "fullName", "Procurement Officer",
                "locale", "en", "roles", List.of("REQUESTER"), "requesterCategory", "LONG_TERM",
                "requesterPosition", "PROJECT_MANAGER", "requesterAgency", "GOVRWANDA"));
        mvc.perform(actors.post_(cbm, employee, "/api/users"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("user.position_not_for_agency"));
        employee.put("requesterPosition", "PROCUREMENT_OFFICER");
        String govEmployee = call(actors.post_(cbm, employee, "/api/users")).get("id").asText();
        mvc.perform(actors.put_(cbm, Map.of("category", "LONG_TERM", "position", "ACTING_PM"),
                        "/api/users/{id}/requester-access", govEmployee))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("user.position_not_for_agency"));
        assertThat(call(actors.get_(cbm, "/api/financing-agencies")).toString()).contains("\"employeesOnly\":true");
        // An agency with consultants cannot become employees-only.
        String euId = null;
        for (JsonNode a : call(actors.get_(cbm, "/api/financing-agencies"))) {
            if ("EU".equals(a.get("code").asText())) euId = a.get("id").asText();
        }
        mvc.perform(actors.put_(cbm, Map.of("employeesOnly", true), "/api/financing-agencies/{id}", euId))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("financing_agency.has_consultants"));
        assertThat(gov).isNotBlank();
        // The administrator neither grants nor removes request access through roles.
        mvc.perform(actors.put_(admin, List.of("READ_ONLY"), "/api/users/{id}/roles", invited))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("user.requesters_cbm_only"));
        assertThat(row.get("accessFrom").asText()).isEqualTo(Time.today().toString());

        // An existing account gets request access over a period; before it starts nothing can be submitted.
        Actor later = actors.login(actors.user(inst, Set.of(), false, null));
        mvc.perform(actors.post_(cbm, Map.of("category", "LONG_TERM"), "/api/users/{id}/requester", later.userId))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("user.requester_position_required"));
        call(actors.post_(cbm, Map.of("category", "SHORT_TERM", "accessFrom", Time.today().plusDays(1).toString(),
                "accessUntil", Time.today().plusDays(9).toString(), "position", "ACTING_PM", "financingAgency", "EU"), "/api/users/{id}/requester", later.userId));
        actors.login(later);
        mvc.perform(actors.post_(later, Map.of("itemType", "C", "title", "x", "description", "y"), "/api/requests"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("request.access_not_started"));
        // Ending access disables an account that had no other role; granting it again reactivates it.
        mvc.perform(actors.delete_(cbm, "/api/users/{id}/requester", later.userId)).andExpect(status().isNoContent());
        mvc.perform(actors.delete_(cbm, "/api/users/{id}/requester", later.userId))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("user.not_requester"));
        call(actors.post_(cbm, Map.of("category", "LONG_TERM"), "/api/users/{id}/requester", later.userId));
        for (JsonNode u : call(actors.get_(cbm, "/api/users"))) {
            if (later.userId.toString().equals(u.get("id").asText())) {
                assertThat(u.get("status").asText()).isEqualTo("ACTIVE");
                assertThat(u.get("roles").toString()).contains("REQUESTER");
            }
        }

        Actor requester = actors.user(inst, Set.of(InstitutionRole.REQUESTER), false, null);
        mvc.perform(actors.put_(admin, Map.of("category", "LONG_TERM"), "/api/users/{id}/requester-access", requester.userId))
                .andExpect(status().isForbidden());
        call(actors.put_(cbm, Map.of("category", "LONG_TERM", "position", "PROCUREMENT_OFFICER", "financingAgency", "EU"),
                "/api/users/{id}/requester-access", requester.userId));
        actors.login(requester);
        // Project staff see no list of the institution's users.
        mvc.perform(actors.get_(requester, "/api/users")).andExpect(status().isForbidden());
        // A contract cannot be signed in the future.
        mvc.perform(actors.post_(requester, Map.of("contractRef", "CT-2026-008", "title", "Road works",
                        "procurementType", "WORKS", "currency", "RWF", "originalValue", "500000000.00",
                        "originalCompletionDate", "2027-06-30", "signedDate", rw.gov.ptc.common.Time.today().plusDays(1).toString()),
                        "/api/contracts"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("contract.signed_in_future"));
        // Nor complete before it is signed.
        mvc.perform(actors.post_(requester, Map.of("contractRef", "CT-2026-008", "title", "Road works",
                        "procurementType", "WORKS", "currency", "RWF", "originalValue", "500000000.00",
                        "originalCompletionDate", "2026-01-31", "signedDate", "2026-02-01"), "/api/contracts"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("contract.completion_before_signature"));
        // The consultant registers the contracts of their financing agency.
        String contract = call(actors.post_(requester, Map.of("contractRef", "CT-2026-009", "title", "Road works",
                "procurementType", "WORKS", "currency", "RWF", "originalValue", "500000000.00",
                "originalCompletionDate", "2027-06-30"), "/api/contracts")).get("id").asText();
        // The consultant opens their own contract, with its timeline.
        assertThat(call(actors.get_(requester, "/api/contracts/{id}/timeline", contract)).path("contract").path("contractRef").asText())
                .isEqualTo("CT-2026-009");
        // ...and corrects its details; the original value stays as registered.
        JsonNode edited = call(actors.put_(requester, Map.of("title", "Road works, phase 1", "status", "ACTIVE",
                "originalValue", "1.00"), "/api/contracts/{id}", contract));
        assertThat(edited.get("title").asText()).isEqualTo("Road works, phase 1");
        assertThat(edited.get("originalValue").decimalValue()).isEqualByComparingTo("500000000.00");
        Actor other = actors.user(inst, Set.of(InstitutionRole.REQUESTER), false, null);
        call(actors.put_(cbm, Map.of("category", "LONG_TERM", "position", "PROJECT_MANAGER"), "/api/users/{id}/requester-access", other.userId));
        actors.login(other);

        // ---- drafting: allowed types, contract reference, documents
        mvc.perform(actors.post_(requester, Map.of("itemType", "A", "title", "x", "description", "y"), "/api/requests"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("request.invalid_type"));
        // A draft may wait for its contract, chosen among the consultant's own agency's contracts.
        assertThat(call(actors.post_(other, Map.of("itemType", "C", "title", "Addendum 2", "description", "Extra drainage"),
                "/api/requests")).get("status").asText()).isEqualTo("DRAFT");
        mvc.perform(actors.post_(other, Map.of("itemType", "C", "title", "Addendum 2", "description", "Extra drainage",
                        "contractId", contract), "/api/requests"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("request.invalid_contract"));
        JsonNode draft = call(actors.post_(requester, Map.of("itemType", "C", "title", "Addendum 2 — drainage works",
                "description", "Additional drainage on km 4–6 found during works", "contractId", contract), "/api/requests"));
        String id = draft.get("id").asText();
        assertThat(draft.get("requestNumber").asText()).matches("REQ-\\d{4}/\\d{4}");
        assertThat(draft.get("status").asText()).isEqualTo("DRAFT");

        mvc.perform(actors.post_(requester, Map.of("declarationConfirmed", true), "/api/requests/{id}/submit", id))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("request.documents_required"));
        mvc.perform(upload(requester, id, "memo.pdf", "application/pdf", "hello".getBytes(StandardCharsets.US_ASCII)))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("request.document_type"));
        mvc.perform(upload(requester, id, "tool.exe", "application/x-msdownload", PDF))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("request.document_type"));
        String doc = actors.body(mvc.perform(upload(requester, id, "C:\\temp\\site-report.pdf", "application/pdf", PDF))
                .andExpect(status().isOk()).andReturn()).get("id").asText();
        // The requester addresses the request to a tender committee of their choice.
        mvc.perform(actors.post_(requester, Map.of("declarationConfirmed", true), "/api/requests/{id}/submit", id))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("request.committee_required"));
        assertThat(call(actors.get_(requester, "/api/requests/committees"))).hasSize(2);
        mvc.perform(actors.put_(requester, Map.of("itemType", "C", "title", "Addendum 2 — drainage works",
                        "description", "Additional drainage on km 4–6 found during works", "contractId", contract,
                        "committeeId", UUID.randomUUID()), "/api/requests/{id}", id))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("request.invalid_committee"));
        call(actors.put_(requester, Map.of("itemType", "C", "title", "Addendum 2 — drainage works",
                "description", "Additional drainage on km 4–6 found during works", "contractId", contract,
                "committeeId", committee), "/api/requests/{id}", id));
        mvc.perform(actors.post_(requester, Map.of("declarationConfirmed", false), "/api/requests/{id}/submit", id))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("request.declaration_required"));

        // A draft is the requester's alone.
        mvc.perform(actors.get_(sec, "/api/requests/{id}", id)).andExpect(status().isNotFound());
        mvc.perform(actors.get_(other, "/api/requests/{id}", id)).andExpect(status().isNotFound());

        call(actors.post_(requester, Map.of("declarationConfirmed", true), "/api/requests/{id}/submit", id));
        mvc.perform(actors.put_(requester, Map.of("itemType", "C", "title", "t", "description", "d", "contractRef", "x"),
                "/api/requests/{id}", id))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("request.not_editable"));

        // ---- officers see it, read the documents, and return or accept it
        JsonNode inbox = call(actors.get_(sec, "/api/requests/inbox"));
        assertThat(inbox).hasSize(1);
        assertThat(inbox.get(0).get("documentCount").asInt()).isEqualTo(1);
        assertThat(inbox.get(0).get("committeeCode").asText()).isEqualTo(call(actors.get_(sec, "/api/committees/{id}", committee)).get("code").asText());
        assertThat(call(actors.get_(cbm, "/api/requests/inbox"))).hasSize(1);
        // The CBM dashboard counts it as awaiting acceptance and lists it.
        JsonNode cbmDash = call(actors.get_(cbm, "/api/dashboard/cbm"));
        assertThat(cbmDash.get("requestCounts").get("awaiting").asInt()).isEqualTo(1);
        assertThat(cbmDash.get("requestCounts").get("total").asInt()).isEqualTo(1);
        assertThat(cbmDash.get("requestsByType").get(0).get("itemType").asText()).isEqualTo("C");
        assertThat(cbmDash.get("requestsAwaiting").get(0).get("id").asText()).isEqualTo(id);
        // The other committee's officers neither see it nor decide on it.
        assertThat(call(actors.get_(chairB, "/api/requests/inbox"))).isEmpty();
        mvc.perform(actors.get_(chairB, "/api/requests/{id}", id)).andExpect(status().isNotFound());
        mvc.perform(actors.post_(chairB, Map.of("reason", "not ours"), "/api/requests/{id}/return", id))
                .andExpect(status().isForbidden());
        mvc.perform(actors.post_(chairB, Map.of("committeeId", committeeB), "/api/requests/{id}/accept", id))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("request.other_committee"));
        mvc.perform(actors.get_(requester, "/api/requests/inbox")).andExpect(status().isForbidden());
        MvcResult file = mvc.perform(actors.get_(chair, "/api/requests/{id}/documents/{d}", id, doc)).andReturn();
        assertThat(file.getResponse().getContentAsByteArray()).isEqualTo(PDF);
        assertThat(file.getResponse().getHeader("Content-Disposition")).contains("site-report.pdf");

        mvc.perform(actors.post_(sec, Map.of(), "/api/requests/{id}/return", id))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("request.reason_required"));
        call(actors.post_(sec, Map.of("reason", "Attach the supervising engineer's report"), "/api/requests/{id}/return", id));
        assertThat(call(actors.get_(requester, "/api/requests/{id}", id)).get("decisionNote").asText())
                .isEqualTo("Attach the supervising engineer's report");
        mvc.perform(upload(requester, id, "engineer-report.pdf", "application/pdf", PDF)).andExpect(status().isOk());
        call(actors.post_(requester, Map.of("declarationConfirmed", true), "/api/requests/{id}/submit", id));

        mvc.perform(actors.post_(cbm, Map.of("committeeId", committee), "/api/requests/{id}/accept", id))
                .andExpect(status().isForbidden());
        // The officer does not choose the contract: the file is linked to the one the requester chose.
        JsonNode accepted = call(actors.post_(sec, Map.of("committeeId", committee), "/api/requests/{id}/accept", id));
        assertThat(accepted.get("status").asText()).isEqualTo("ACCEPTED");
        String fileId = accepted.get("fileId").asText();
        assertThat(call(actors.get_(sec, "/api/files/{id}", fileId)).get("contract").get("id").asText()).isEqualTo(contract);
        mvc.perform(actors.post_(sec, Map.of("reason", "late"), "/api/requests/{id}/return", id)).andExpect(status().isConflict());

        // ---- the requester follows the file, not the committee's work
        JsonNode mine = call(actors.get_(requester, "/api/requests/{id}", id));
        assertThat(mine.get("file").get("fileNumber").asText()).matches("F-\\d{4}/\\d{4}");
        assertThat(mine.get("file").get("stage").asText()).isEqualTo("RECEIVED");
        mvc.perform(actors.get_(requester, "/api/files/{id}", fileId)).andExpect(status().is4xxClientError());
        JsonNode behind = call(actors.get_(sec, "/api/files/{id}/request", fileId));
        assertThat(behind.get("documents")).hasSize(2);
        assertThat(call(actors.get_(requester, "/api/requests/mine"))).hasSize(1);


        // ---- a submitted request goes straight onto a session agenda
        String h = call(actors.post_(requester, Map.of("itemType", "H", "title", "Site handover delay",
                "description", "Advise on the six-week delay in handing over the site", "committeeId", committee), "/api/requests")).get("id").asText();
        mvc.perform(upload(requester, h, "handover.pdf", "application/pdf", PDF)).andExpect(status().isOk());
        call(actors.post_(requester, Map.of("declarationConfirmed", true), "/api/requests/{id}/submit", h));
        String session = call(actors.post_(chair, Map.of("committeeId", committee, "kind", "ORDINARY",
                "scheduledAt", java.time.Instant.now().plus(2, java.time.temporal.ChronoUnit.HOURS).toString(),
                "shortNoticeReason", "Contractor waiting for the committee's advice"), "/api/sessions")).get("id").asText();
        mvc.perform(actors.post_(sec, Map.of("sessionId", session, "activities", List.of("DOCUMENT_REVIEW")), "/api/requests/{id}/schedule", h))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("agenda.activity_unknown"));
        assertThat(call(actors.get_(sec, "/api/requests/{id}", h)).get("status").asText()).isEqualTo("SUBMITTED");
        JsonNode scheduled = call(actors.post_(sec, Map.of("sessionId", session, "activities", List.of("REFERRAL_REVIEW")),
                "/api/requests/{id}/schedule", h));
        assertThat(scheduled.get("status").asText()).isEqualTo("ACCEPTED");
        JsonNode agendaItem = call(actors.get_(sec, "/api/sessions/{id}", session)).get("agenda").get(0);
        assertThat(agendaItem.get("fileId").asText()).isEqualTo(scheduled.get("fileId").asText());
        assertThat(agendaItem.get("activities").get(0).get("activityCode").asText()).isEqualTo("REFERRAL_REVIEW");
        JsonNode progress = call(actors.get_(requester, "/api/requests/{id}", h)).get("file");
        assertThat(progress.get("stage").asText()).isEqualTo("SCHEDULED");
        assertThat(progress.get("nextSession").get("sessionNumber").asText()).matches("PTCA \\d{4}/\\d{3}");
        JsonNode listed = null;
        for (JsonNode x : call(actors.get_(requester, "/api/requests/mine"))) {
            if (h.equals(x.get("id").asText())) listed = x;
        }
        assertThat(listed.get("nextSessionNumber").asText()).isEqualTo(progress.get("nextSession").get("sessionNumber").asText());

        // ---- scheduling a session with its agenda: a normal file and a submitted request, all or nothing
        // (an extension of another contract: the amendment of the first one is still in progress)
        String contract2 = call(actors.post_(requester, Map.of("contractRef", "CT-2026-010", "title", "Bridge works",
                "procurementType", "WORKS", "currency", "RWF", "originalValue", "300000000.00",
                "originalCompletionDate", "2027-06-30"), "/api/contracts")).get("id").asText();
        String d = call(actors.post_(requester, Map.of("itemType", "D", "title", "Extension of 60 days",
                "description", "Rains delayed the works", "contractId", contract2, "committeeId", committee,
                "requestedCompletionDate", "2099-12-31", "extensionGround", "FORCE_MAJEURE"), "/api/requests")).get("id").asText();
        mvc.perform(upload(requester, d, "rain-log.pdf", "application/pdf", PDF)).andExpect(status().isOk());
        call(actors.post_(requester, Map.of("declarationConfirmed", true), "/api/requests/{id}/submit", d));
        JsonNode options = call(actors.get_(sec, "/api/sessions/activity-options?fileId={f}", fileId));
        assertThat(options.get("allowed").toString()).contains("AMENDMENT_REVIEW");
        // One session a day per committee, whatever its kind: the same day is refused, even with an agenda.
        mvc.perform(actors.post_(sec, Map.of("committeeId", committee, "kind", "EXTRAORDINARY",
                        "scheduledAt", java.time.Instant.now().plus(3, java.time.temporal.ChronoUnit.HOURS).toString(),
                        "shortNoticeReason", "Urgent"), "/api/sessions"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("session.same_day"))
                .andExpect(jsonPath("$.params.sessionNumber").exists());
        Map<String, Object> base = Map.of("committeeId", committee, "kind", "ORDINARY",
                "scheduledAt", java.time.Instant.now().plus(1, java.time.temporal.ChronoUnit.DAYS).toString(),
                "shortNoticeReason", "Two contract matters need a decision this week");
        var failing = new java.util.HashMap<String, Object>(base);
        failing.put("items", List.of(Map.of("fileId", fileId, "activities", List.of("AMENDMENT_REVIEW"))));
        failing.put("requests", List.of(Map.of("requestId", d, "activities", List.of("AMENDMENT_REVIEW"))));
        mvc.perform(actors.post_(sec, failing, "/api/sessions"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("agenda.activity_unknown"));
        assertThat(call(actors.get_(sec, "/api/requests/{id}", d)).get("status").asText()).isEqualTo("SUBMITTED");
        var ok = new java.util.HashMap<String, Object>(failing);
        ok.put("requests", List.of(Map.of("requestId", d, "activities", List.of("EXTENSION_REVIEW", "RECOMMENDATION"))));
        String withAgenda = call(actors.post_(sec, ok, "/api/sessions")).get("id").asText();
        JsonNode agenda = call(actors.get_(sec, "/api/sessions/{id}", withAgenda)).get("agenda");
        assertThat(agenda).hasSize(2);
        assertThat(agenda.get(0).get("fileId").asText()).isEqualTo(fileId);
        assertThat(agenda.get(1).get("activities")).hasSize(2);
        assertThat(call(actors.get_(requester, "/api/requests/{id}", d)).get("file").get("stage").asText()).isEqualTo("SCHEDULED");

        // ---- short-term access ends on its date: the account is disabled
        Owner.jdbc().update("UPDATE app_user SET requester_category = 'SHORT_TERM', access_from = ?, access_until = ? WHERE id = ?",
                Time.today().minusDays(10), Time.today().minusDays(1), other.userId);
        int ended = TenantContext.callAs(new TenantContext.Scope(inst, null, false), () -> requesterAccess.offboardExpired(Time.today()));
        assertThat(ended).isEqualTo(1);
        assertThat(Owner.jdbc().queryForObject("SELECT status FROM app_user WHERE id = ?", String.class, other.userId))
                .isEqualTo("DISABLED");
        mvc.perform(actors.get_(other, "/api/requests/mine")).andExpect(status().isUnauthorized());

        // An extension cannot be submitted without the contract it is about.
        String noContract = call(actors.post_(requester, Map.of("itemType", "D", "title", "Extension of 30 days",
                "description", "Late delivery of materials", "committeeId", committee),
                "/api/requests")).get("id").asText();
        mvc.perform(upload(requester, noContract, "letter.pdf", "application/pdf", PDF)).andExpect(status().isOk());
        mvc.perform(actors.post_(requester, Map.of("declarationConfirmed", true), "/api/requests/{id}/submit", noContract))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("request.contract_required"));

        // A ToR review (type B) needs no supporting document, and so no declaration.
        JsonNode tor = call(actors.post_(requester, Map.of("itemType", "B", "title", "ToR for the feasibility study",
                "description", "Review the terms of reference before publication", "committeeId", committee,
                "contractId", contract), "/api/requests"));
        // Only an amendment or extension names a contract.
        assertThat(tor.get("contractId").isNull()).isTrue();
        assertThat(call(actors.get_(requester, "/api/requests/{id}", tor.get("id").asText())).get("documentsRequired").asBoolean()).isFalse();
        assertThat(call(actors.post_(requester, Map.of("declarationConfirmed", false), "/api/requests/{id}/submit",
                tor.get("id").asText())).get("status").asText()).isEqualTo("SUBMITTED");
        JsonNode torFile = call(actors.post_(sec, Map.of("committeeId", committee), "/api/requests/{id}/accept", tor.get("id").asText()));
        assertThat(torFile.toString()).contains("ACCEPTED");
    }
}
