package rw.gov.ptc.committee;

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
import rw.gov.ptc.common.Time;
import rw.gov.ptc.support.IntegrationTest;
import rw.gov.ptc.support.Owner;
import rw.gov.ptc.support.TestBeans;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Officer work is the Chairperson's; the Secretary keeps attendance, agenda, activities and minutes; the Chairperson
 * hands the rest, for a period, to the Vice-Chairperson or the Secretary, one at a time.
 */
@AutoConfigureMockMvc
class ChairDelegationTest extends IntegrationTest {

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

    private Map<String, Object> period(int from, int to, Actor who) {
        return Map.of("delegateUserId", who.userId, "startsOn", Time.today().plusDays(from).toString(),
                "endsOn", Time.today().plusDays(to).toString(), "reason", "Mission abroad");
    }

    @Test
    void theChairpersonDelegatesOfficerWorkForAPeriod() throws Exception {
        actors = new TestActors(mvc, json, identity, mailer);
        UUID inst = TestActors.newInstitution("CD");
        Actor cbm = actors.login(actors.user(inst, Set.of(InstitutionRole.CBM), false, null));
        UUID committee = UUID.fromString(call(actors.post_(cbm, actors.committee(cbm, "PTC D", Time.today()),
                "/api/committees")).get("id").asText());
        Actor chair = actors.user(inst, Set.of(), false, null);
        Actor vice = actors.user(inst, Set.of(), false, null);
        Actor sec = actors.user(inst, Set.of(), true, null);
        Actor member = actors.user(inst, Set.of(), false, null);
        String secSeat = null;
        for (Object[] seat : new Object[][]{{chair, "CHAIRPERSON"}, {vice, "VICE_CHAIRPERSON"}, {sec, "SECRETARY"}, {member, "MEMBER"}}) {
            JsonNode r = call(actors.post_(cbm, Map.of("appointmentRef", "PTC/APPT/2026/09", "userId", ((Actor) seat[0]).userId,
                    "role", seat[1]), "/api/committees/{id}/members", committee));
            if ("SECRETARY".equals(seat[1])) {
                secSeat = r.get("membership").get("id").asText();
            }
            actors.login((Actor) seat[0]);
        }
        Map<String, Object> newSession = Map.of("committeeId", committee, "kind", "ORDINARY",
                "scheduledAt", Instant.now().plus(10, ChronoUnit.DAYS).toString(), "location", "Board room");
        Map<String, Object> newFile = Map.of("committeeId", committee, "itemType", "B", "title", "ToR");

        // ---- by default, the Chairperson's
        for (Actor a : List.of(vice, sec)) {
            mvc.perform(actors.post_(a, newSession, "/api/sessions")).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.code").value("committee.acting_chair_required"));
            mvc.perform(actors.post_(a, newFile, "/api/files")).andExpect(status().isForbidden());
        }
        String file = call(actors.post_(chair, newFile, "/api/files")).get("id").asText();
        String session = call(actors.post_(chair, newSession, "/api/sessions")).get("id").asText();
        // The Secretary keeps the secretarial work; the Vice-Chairperson does not.
        call(actors.post_(sec, Map.of("fileId", file, "itemType", "B", "activities", List.of("DOCUMENT_REVIEW")),
                "/api/sessions/{id}/agenda", session));
        call(actors.put_(sec, Map.of("status", "ABSENT_WITH_PERMISSION"), "/api/sessions/{id}/attendance/{m}", session, secSeat));
        mvc.perform(actors.put_(vice, Map.of("status", "PRESENT"), "/api/sessions/{id}/attendance/{m}", session, secSeat))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("committee.secretarial_required"));
        JsonNode rights = call(actors.get_(sec, "/api/me/officer-rights")).get(0);
        assertThat(rights.get("actsAsChair").asBoolean()).isFalse();
        assertThat(rights.get("secretarial").asBoolean()).isTrue();

        // ---- only the Chairperson delegates, to the Vice-Chairperson or the Secretary
        mvc.perform(actors.post_(vice, period(0, 0, vice), "/api/committees/{id}/delegations", committee))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("committee.chairperson_required"));
        mvc.perform(actors.post_(chair, period(0, 0, member), "/api/committees/{id}/delegations", committee))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("delegation.invalid_delegate"));
        mvc.perform(actors.post_(chair, period(-1, 0, vice), "/api/committees/{id}/delegations", committee))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("delegation.past"));
        mvc.perform(actors.post_(chair, period(2, 1, vice), "/api/committees/{id}/delegations", committee))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("delegation.invalid_range"));

        // ---- one day, to the Vice-Chairperson
        String today = call(actors.post_(chair, period(0, 0, vice), "/api/committees/{id}/delegations", committee)).get("id").asText();
        call(actors.post_(vice, Map.of("committeeId", committee, "itemType", "B", "title", "ToR 2"), "/api/files"));
        mvc.perform(actors.post_(sec, newFile, "/api/files")).andExpect(status().isForbidden());
        assertThat(call(actors.get_(vice, "/api/me/officer-rights")).get(0).get("actsAsChair").asBoolean()).isTrue();
        assertThat(Owner.jdbc().queryForObject("SELECT count(*) FROM notification WHERE user_id = ? AND kind = 'CHAIR_DELEGATED'",
                Integer.class, vice.userId)).isEqualTo(1);
        // One delegate at a time.
        mvc.perform(actors.post_(chair, period(0, 3, sec), "/api/committees/{id}/delegations", committee))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("delegation.overlap"));
        // A later period, to the Secretary, does not start yet.
        call(actors.post_(chair, period(1, 5, sec), "/api/committees/{id}/delegations", committee));
        mvc.perform(actors.post_(sec, newFile, "/api/files")).andExpect(status().isForbidden());
        JsonNode list = call(actors.get_(member, "/api/committees/{id}/delegations", committee));
        assertThat(list).hasSize(2);
        assertThat(list.findValuesAsText("state")).containsExactlyInAnyOrder("ACTIVE", "UPCOMING");

        // ---- the Chairperson takes it back
        call(actors.post_(chair, Map.of(), "/api/committees/{id}/delegations/{d}/revoke", committee, today));
        mvc.perform(actors.post_(vice, newFile, "/api/files")).andExpect(status().isForbidden());
        mvc.perform(actors.post_(chair, Map.of(), "/api/committees/{id}/delegations/{d}/revoke", committee, today))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("delegation.ended"));
        // Once revoked, its days are free again.
        call(actors.post_(chair, period(0, 0, sec), "/api/committees/{id}/delegations", committee));
        call(actors.post_(sec, newFile, "/api/files"));

        // The Chairperson keeps every officer act while a delegation runs.
        call(actors.post_(chair, newFile, "/api/files"));

        // ---- open-ended: until the Chairperson takes it back
        for (JsonNode d : call(actors.get_(member, "/api/committees/{id}/delegations", committee))) {
            if ("ACTIVE".equals(d.get("state").asText()) || "UPCOMING".equals(d.get("state").asText())) {
                call(actors.post_(chair, Map.of(), "/api/committees/{id}/delegations/{d}/revoke", committee, d.get("id").asText()));
            }
        }
        String open = call(actors.post_(chair, Map.of("delegateUserId", vice.userId, "startsOn", Time.today().toString()),
                "/api/committees/{id}/delegations", committee)).get("id").asText();
        assertThat(call(actors.get_(vice, "/api/me/officer-rights")).get(0).get("actsAsChair").asBoolean()).isTrue();
        call(actors.post_(vice, newFile, "/api/files"));
        call(actors.post_(chair, newFile, "/api/files"));
        assertThat(Owner.jdbc().queryForObject("SELECT count(*) FROM notification WHERE user_id = ? AND kind = 'CHAIR_DELEGATED_OPEN'",
                Integer.class, vice.userId)).isEqualTo(1);
        // Nothing else can be planned while it runs.
        mvc.perform(actors.post_(chair, period(30, 31, sec), "/api/committees/{id}/delegations", committee))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("delegation.overlap_open"));
        call(actors.post_(chair, Map.of(), "/api/committees/{id}/delegations/{d}/revoke", committee, open));
        mvc.perform(actors.post_(vice, newFile, "/api/files")).andExpect(status().isForbidden());

        // ---- with no Chairperson seated, the Vice-Chairperson acts
        Owner.jdbc().update("UPDATE committee_membership SET status = 'ENDED' WHERE committee_id = ? AND user_id = ?",
                committee, chair.userId);
        call(actors.post_(vice, newFile, "/api/files"));
    }
}
