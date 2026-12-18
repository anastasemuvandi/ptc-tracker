package rw.gov.ptc.session;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import rw.gov.ptc.common.Ids;
import rw.gov.ptc.common.Time;
import rw.gov.ptc.support.IntegrationTest;
import rw.gov.ptc.support.Owner;
import rw.gov.ptc.support.TestBeans;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** A cancelled session's agenda is never dropped: it moves to the next session, a chosen one, or a new one. */
@AutoConfigureMockMvc
class SessionCancelTest extends IntegrationTest {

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

    private String session(Actor chair, UUID committee, int days, String... files) throws Exception {
        List<Map<String, Object>> items = new ArrayList<>();
        for (String f : files) {
            items.add(Map.of("fileId", f, "activities", List.of("DOCUMENT_REVIEW")));
        }
        return call(actors.post_(chair, Map.of("committeeId", committee, "kind", "ORDINARY",
                "scheduledAt", Instant.now().plus(days, ChronoUnit.DAYS).toString(), "location", "Board room",
                "shortNoticeReason", "Urgent", "items", items), "/api/sessions")).get("id").asText();
    }

    private List<String> agendaFiles(Actor a, String session) throws Exception {
        List<String> out = new ArrayList<>();
        for (JsonNode i : call(actors.get_(a, "/api/sessions/{id}", session)).get("agenda")) {
            out.add(i.get("fileId").asText());
        }
        return out;
    }

    @Test
    void theAgendaOfACancelledSessionMoves() throws Exception {
        actors = new TestActors(mvc, json, identity, mailer);
        UUID inst = TestActors.newInstitution("SC");
        Actor cbm = actors.login(actors.user(inst, Set.of(InstitutionRole.CBM), false, null));
        UUID committee = UUID.fromString(call(actors.post_(cbm, actors.committee(cbm, "PTC C", Time.today()),
                "/api/committees")).get("id").asText());
        Actor chair = actors.user(inst, Set.of(), false, null);
        Actor sec = actors.user(inst, Set.of(), true, null);
        Actor member = actors.user(inst, Set.of(), false, null);
        call(actors.post_(cbm, Map.of("appointmentRef", "PTC/APPT/2026/01", "userId", chair.userId, "role", "CHAIRPERSON"), "/api/committees/{id}/members", committee));
        call(actors.post_(cbm, Map.of("appointmentRef", "PTC/APPT/2026/01", "userId", sec.userId, "role", "SECRETARY"), "/api/committees/{id}/members", committee));
        call(actors.post_(cbm, Map.of("appointmentRef", "PTC/APPT/2026/01", "userId", member.userId, "role", "MEMBER"), "/api/committees/{id}/members", committee));
        actors.login(chair);
        actors.login(sec);
        actors.login(member);
        actors.delegate(chair, committee, sec);
        String fileA = call(actors.post_(sec, Map.of("committeeId", committee, "itemType", "B", "title", "ToR A"), "/api/files")).get("id").asText();
        String fileB = call(actors.post_(sec, Map.of("committeeId", committee, "itemType", "B", "title", "ToR B"), "/api/files")).get("id").asText();

        String first = session(chair, committee, 1, fileA);
        String second = session(chair, committee, 2, fileB);

        // Never dropped, and the destination is said.
        mvc.perform(actors.post_(sec, Map.of("status", "CANCELLED"), "/api/sessions/{id}/status", first))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("session.agenda_to_move"));
        mvc.perform(actors.post_(sec, Map.of(), "/api/sessions/{id}/cancel", first))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("session.agenda_destination_required"));
        mvc.perform(actors.post_(member, Map.of("agenda", "NEXT"), "/api/sessions/{id}/cancel", first))
                .andExpect(status().isForbidden());

        // ---- to the next session
        JsonNode r = call(actors.post_(sec, Map.of("agenda", "NEXT", "reason", "Chairperson travelling"), "/api/sessions/{id}/cancel", first));
        assertThat(r.get("session").get("status").asText()).isEqualTo("CANCELLED");
        assertThat(r.get("movedTo").get("id").asText()).isEqualTo(second);
        assertThat(r.get("moved").asInt()).isEqualTo(1);
        assertThat(agendaFiles(sec, first)).isEmpty();
        assertThat(agendaFiles(sec, second)).containsExactly(fileB, fileA);
        assertThat(Owner.jdbc().queryForObject("SELECT count(*) FROM notification WHERE user_id = ? AND kind = 'SESSION_CANCELLED_MOVED'",
                Integer.class, member.userId)).isEqualTo(1);
        JsonNode movedItem = call(actors.get_(sec, "/api/sessions/{id}", second)).get("agenda").get(1);
        assertThat(movedItem.get("position").asInt()).isEqualTo(2);
        assertThat(movedItem.get("activities").get(0).get("activityCode").asText()).isEqualTo("DOCUMENT_REVIEW");

        // ---- to a chosen session: a file already there keeps one item
        String third = session(chair, committee, 3, fileB);
        mvc.perform(actors.post_(sec, Map.of("agenda", "SESSION", "targetSessionId", first), "/api/sessions/{id}/cancel", third))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("session.invalid_target"));
        call(actors.post_(sec, Map.of("agenda", "SESSION", "targetSessionId", second), "/api/sessions/{id}/cancel", third));
        assertThat(agendaFiles(sec, second)).containsExactly(fileB, fileA);

        // Should a declaration already exist on file A's item (members declare once present), it is never altered.
        String itemA = call(actors.get_(sec, "/api/sessions/{id}", second)).get("agenda").get(1).get("id").asText();
        Owner.jdbc().update("""
                INSERT INTO coi_declaration (id, institution_id, session_id, agenda_item_id, file_id, user_id, has_interest,
                                             interest_kind, details, step_up_verified_at)
                VALUES (?, ?, ?, ?, ?, ?, true, 'INDIRECT', 'Related to the consultant', now())
                """, Ids.newId(), inst, UUID.fromString(second), UUID.fromString(itemA), UUID.fromString(fileA), member.userId);

        // ---- to a session scheduled now, on the day the cancellation freed
        JsonNode moved = call(actors.post_(chair, Map.of("agenda", "NEW_SESSION", "newSession", Map.of(
                "scheduledAt", Instant.now().plus(1, ChronoUnit.DAYS).plus(1, ChronoUnit.HOURS).toString(),
                "shortNoticeReason", "Rescheduled")), "/api/sessions/{id}/cancel", second));
        String fresh = moved.get("movedTo").get("id").asText();
        assertThat(moved.get("movedTo").get("sessionNumber").asText()).startsWith("PTCC ");
        assertThat(agendaFiles(sec, fresh)).containsExactly(fileB, fileA);
        // The declared item stays on the cancelled session's record; the file has a new item, to declare again.
        assertThat(agendaFiles(sec, second)).containsExactly(fileA);
        String newItemA = call(actors.get_(sec, "/api/sessions/{id}", fresh)).get("agenda").get(1).get("id").asText();
        assertThat(newItemA).isNotEqualTo(itemA);
        assertThat(Owner.jdbc().queryForObject("SELECT count(*) FROM coi_declaration WHERE agenda_item_id = ? AND session_id = ?",
                Integer.class, UUID.fromString(itemA), UUID.fromString(second))).isEqualTo(1);
        assertThat(Owner.jdbc().queryForObject("SELECT count(*) FROM coi_declaration WHERE agenda_item_id = ?",
                Integer.class, UUID.fromString(newItemA))).isZero();
        assertThat(call(actors.get_(sec, "/api/sessions/{id}", fresh)).get("agenda").get(1).get("activities")).hasSize(1);
        assertThat(call(actors.get_(sec, "/api/sessions/{id}", fresh)).get("session").get("location").asText()).isEqualTo("Board room");

        // Without an agenda, a cancellation needs no destination.
        String empty = session(chair, committee, 4);
        assertThat(call(actors.post_(sec, Map.of(), "/api/sessions/{id}/cancel", empty)).get("movedTo").isNull()).isTrue();
        // With no upcoming session left, "next" is refused.
        String last = session(chair, committee, 5, fileA);
        call(actors.post_(sec, Map.of("agenda", "SESSION", "targetSessionId", fresh), "/api/sessions/{id}/cancel", last));
        String only = fresh;
        call(actors.post_(sec, Map.of("agenda", "NEW_SESSION", "newSession", Map.of(
                "scheduledAt", Instant.now().plus(6, ChronoUnit.DAYS).toString(), "shortNoticeReason", "Again")),
                "/api/sessions/{id}/cancel", only));
    }

    @Test
    void oneAgendaItemMovesToAnotherSession() throws Exception {
        actors = new TestActors(mvc, json, identity, mailer);
        UUID inst = TestActors.newInstitution("SM");
        Actor cbm = actors.login(actors.user(inst, Set.of(InstitutionRole.CBM), false, null));
        UUID committee = UUID.fromString(call(actors.post_(cbm, actors.committee(cbm, "PTC M", Time.today()),
                "/api/committees")).get("id").asText());
        Actor chair = actors.user(inst, Set.of(), false, null);
        Actor sec = actors.user(inst, Set.of(), true, null);
        Actor member = actors.user(inst, Set.of(), false, null);
        call(actors.post_(cbm, Map.of("appointmentRef", "PTC/APPT/2026/02", "userId", chair.userId, "role", "CHAIRPERSON"), "/api/committees/{id}/members", committee));
        call(actors.post_(cbm, Map.of("appointmentRef", "PTC/APPT/2026/02", "userId", sec.userId, "role", "SECRETARY"), "/api/committees/{id}/members", committee));
        call(actors.post_(cbm, Map.of("appointmentRef", "PTC/APPT/2026/02", "userId", member.userId, "role", "MEMBER"), "/api/committees/{id}/members", committee));
        actors.login(chair);
        actors.login(sec);
        actors.login(member);
        actors.delegate(chair, committee, sec);
        String fileA = call(actors.post_(sec, Map.of("committeeId", committee, "itemType", "B", "title", "ToR A"), "/api/files")).get("id").asText();
        String fileB = call(actors.post_(sec, Map.of("committeeId", committee, "itemType", "B", "title", "ToR B"), "/api/files")).get("id").asText();
        String fileC = call(actors.post_(sec, Map.of("committeeId", committee, "itemType", "B", "title", "ToR C"), "/api/files")).get("id").asText();

        String first = session(chair, committee, 1, fileA, fileB, fileC);
        String second = session(chair, committee, 2);
        JsonNode agenda = call(actors.get_(sec, "/api/sessions/{id}", first)).get("agenda");
        String itemA = agenda.get(0).get("id").asText();
        String itemB = agenda.get(1).get("id").asText();
        String itemC = agenda.get(2).get("id").asText();

        mvc.perform(actors.post_(member, Map.of("agenda", "NEXT"), "/api/sessions/{id}/agenda/{item}/move", first, itemA))
                .andExpect(status().isForbidden());
        mvc.perform(actors.post_(sec, Map.of(), "/api/sessions/{id}/agenda/{item}/move", first, itemA))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("session.agenda_destination_required"));

        // ---- to the next session; the session itself goes on
        JsonNode r = call(actors.post_(sec, Map.of("agenda", "NEXT"), "/api/sessions/{id}/agenda/{item}/move", first, itemA));
        assertThat(r.get("movedTo").get("id").asText()).isEqualTo(second);
        assertThat(agendaFiles(sec, first)).containsExactly(fileB, fileC);
        assertThat(agendaFiles(sec, second)).containsExactly(fileA);
        assertThat(call(actors.get_(sec, "/api/sessions/{id}", first)).get("session").get("status").asText()).isEqualTo("PLANNED");
        assertThat(call(actors.get_(sec, "/api/sessions/{id}", second)).get("agenda").get(0).get("activities")).hasSize(1);
        assertThat(Owner.jdbc().queryForObject("SELECT count(*) FROM notification WHERE user_id = ? AND kind = 'AGENDA_ITEM_MOVED'",
                Integer.class, member.userId)).isEqualTo(1);

        // ---- to a new session
        JsonNode n = call(actors.post_(chair, Map.of("agenda", "NEW_SESSION", "newSession", Map.of(
                "scheduledAt", Instant.now().plus(3, ChronoUnit.DAYS).toString(), "shortNoticeReason", "Long item")),
                "/api/sessions/{id}/agenda/{item}/move", first, itemB));
        String fresh = n.get("movedTo").get("id").asText();
        assertThat(agendaFiles(sec, fresh)).containsExactly(fileB);
        assertThat(agendaFiles(sec, first)).containsExactly(fileC);

        // ---- to a chosen session, never itself
        mvc.perform(actors.post_(sec, Map.of("agenda", "SESSION", "targetSessionId", first), "/api/sessions/{id}/agenda/{item}/move", first, itemC))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("session.invalid_target"));

        // An item whose activities are recorded is carried over, not moved.
        Owner.jdbc().update("UPDATE agenda_activity SET status = 'COMPLETED' WHERE agenda_item_id = ?", UUID.fromString(itemC));
        mvc.perform(actors.post_(sec, Map.of("agenda", "SESSION", "targetSessionId", fresh), "/api/sessions/{id}/agenda/{item}/move", first, itemC))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("agenda.move_recorded"));
        Owner.jdbc().update("UPDATE agenda_activity SET status = 'PLANNED' WHERE agenda_item_id = ?", UUID.fromString(itemC));

        // A declared item stays, deferred, on the session's record; the file gets a new item where it goes.
        Owner.jdbc().update("""
                INSERT INTO coi_declaration (id, institution_id, session_id, agenda_item_id, file_id, user_id, has_interest,
                                             interest_kind, details, step_up_verified_at)
                VALUES (?, ?, ?, ?, ?, ?, true, 'INDIRECT', 'Related to the consultant', now())
                """, Ids.newId(), inst, UUID.fromString(first), UUID.fromString(itemC), UUID.fromString(fileC), member.userId);
        call(actors.post_(sec, Map.of("agenda", "SESSION", "targetSessionId", fresh), "/api/sessions/{id}/agenda/{item}/move", first, itemC));
        assertThat(agendaFiles(sec, fresh)).containsExactly(fileB, fileC);
        JsonNode left = call(actors.get_(sec, "/api/sessions/{id}", first)).get("agenda");
        assertThat(left).hasSize(1);
        assertThat(left.get(0).get("status").asText()).isEqualTo("DEFERRED");
        assertThat(left.get(0).get("activities")).isEmpty();
        mvc.perform(actors.post_(sec, Map.of("agenda", "NEXT"), "/api/sessions/{id}/agenda/{item}/move", first, itemC))
                .andExpect(status().isNotFound());
    }

    @Test
    void aSessionOrSomeOfItsItemsArePostponed() throws Exception {
        actors = new TestActors(mvc, json, identity, mailer);
        UUID inst = TestActors.newInstitution("SP");
        Actor cbm = actors.login(actors.user(inst, Set.of(InstitutionRole.CBM), false, null));
        UUID committee = UUID.fromString(call(actors.post_(cbm, actors.committee(cbm, "PTC P", Time.today()),
                "/api/committees")).get("id").asText());
        Actor chair = actors.user(inst, Set.of(), false, null);
        Actor sec = actors.user(inst, Set.of(), true, null);
        Actor member = actors.user(inst, Set.of(), false, null);
        call(actors.post_(cbm, Map.of("appointmentRef", "PTC/APPT/2026/03", "userId", chair.userId, "role", "CHAIRPERSON"), "/api/committees/{id}/members", committee));
        call(actors.post_(cbm, Map.of("appointmentRef", "PTC/APPT/2026/03", "userId", sec.userId, "role", "SECRETARY"), "/api/committees/{id}/members", committee));
        call(actors.post_(cbm, Map.of("appointmentRef", "PTC/APPT/2026/03", "userId", member.userId, "role", "MEMBER"), "/api/committees/{id}/members", committee));
        actors.login(chair);
        actors.login(sec);
        actors.login(member);
        actors.delegate(chair, committee, sec);
        String fileA = call(actors.post_(sec, Map.of("committeeId", committee, "itemType", "B", "title", "ToR A"), "/api/files")).get("id").asText();
        String fileB = call(actors.post_(sec, Map.of("committeeId", committee, "itemType", "B", "title", "ToR B"), "/api/files")).get("id").asText();
        String fileC = call(actors.post_(sec, Map.of("committeeId", committee, "itemType", "B", "title", "ToR C"), "/api/files")).get("id").asText();

        String first = session(chair, committee, 1, fileA, fileB, fileC);
        String second = session(chair, committee, 2);
        rw.gov.ptc.support.Owner.jdbc().update(
                "UPDATE committee_session SET scheduled_at = now() + interval '1 minute' WHERE id = ?::uuid", first);
        call(actors.post_(sec, Map.of("status", "IN_PROGRESS", "reason", "Members available early"), "/api/sessions/{id}/status", first));
        JsonNode agenda = call(actors.get_(sec, "/api/sessions/{id}", first)).get("agenda");
        String itemA = agenda.get(0).get("id").asText();
        String itemB = agenda.get(1).get("id").asText();

        // ---- some items, together, to one session
        mvc.perform(actors.post_(sec, Map.of("itemIds", List.of(), "agenda", "NEXT"), "/api/sessions/{id}/agenda/move", first))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("agenda.items_required"));
        JsonNode r = call(actors.post_(sec, Map.of("itemIds", List.of(itemA, itemB), "agenda", "NEXT", "reason", "Time ran out"),
                "/api/sessions/{id}/agenda/move", first));
        assertThat(r.get("moved").asInt()).isEqualTo(2);
        assertThat(agendaFiles(sec, second)).containsExactly(fileA, fileB);
        assertThat(agendaFiles(sec, first)).containsExactly(fileC);

        // ---- the whole open session, while nothing is recorded; a reason is required
        mvc.perform(actors.post_(sec, Map.of("agenda", "NEXT"), "/api/sessions/{id}/postpone", first))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("session.postpone_reason_required"));
        Owner.jdbc().update("UPDATE agenda_activity SET status = 'COMPLETED' WHERE session_id = ?", UUID.fromString(first));
        mvc.perform(actors.post_(sec, Map.of("agenda", "NEXT", "reason", "No quorum"), "/api/sessions/{id}/postpone", first))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("session.postpone_started"));
        Owner.jdbc().update("UPDATE agenda_activity SET status = 'PLANNED' WHERE session_id = ?", UUID.fromString(first));
        JsonNode p = call(actors.post_(sec, Map.of("agenda", "SESSION", "targetSessionId", second, "reason", "No quorum"),
                "/api/sessions/{id}/postpone", first));
        assertThat(p.get("session").get("status").asText()).isEqualTo("CANCELLED");
        assertThat(agendaFiles(sec, second)).containsExactly(fileA, fileB, fileC);
        assertThat(Owner.jdbc().queryForObject("SELECT count(*) FROM notification WHERE user_id = ? AND kind = 'SESSION_POSTPONED'",
                Integer.class, member.userId)).isEqualTo(1);
    }
}
