package rw.gov.ptc.committee;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import rw.gov.ptc.auth.api.IdentityAdmin;
import rw.gov.ptc.auth.api.InstitutionRole;
import rw.gov.ptc.auth.internal.TestActors.Actor;
import rw.gov.ptc.auth.internal.TestActors;
import rw.gov.ptc.common.Time;
import rw.gov.ptc.support.IntegrationTest;
import rw.gov.ptc.support.Owner;
import rw.gov.ptc.support.TestBeans;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@AutoConfigureMockMvc
class CommitteeCompositionTest extends IntegrationTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper json;
    @Autowired
    IdentityAdmin identity;
    @Autowired
    TestBeans.CapturingMailer mailer;

    TestActors actors;
    UUID inst;
    Actor cbm;

    @BeforeEach
    void setUp() throws Exception {
        actors = new TestActors(mvc, json, identity, mailer);
        inst = TestActors.newInstitution("CC");
        cbm = actors.login(actors.user(inst, Set.of(InstitutionRole.CBM), false, "CBM"));
    }

    private UUID committee(String code, Map<String, Object> extra) throws Exception {
        var body = new java.util.HashMap<String, Object>(Map.of("name", "Committee " + code, "periodStart", Time.today().toString()));
        body.putAll(extra);
        MvcResult r = mvc.perform(actors.post_(cbm, body, "/api/committees")).andExpect(status().isOk()).andReturn();
        return UUID.fromString(actors.body(r).get("id").asText());
    }

    private MvcResult appoint(UUID committee, Actor who, String role) throws Exception {
        return mvc.perform(actors.post_(cbm, Map.of("appointmentRef", "PTC/APPT/2026/01", "userId", who.userId, "role", role), "/api/committees/{id}/members", committee))
                .andReturn();
    }

    @Test
    void cbmChangesTheRoleOfASeat() throws Exception {
        UUID c = committee("r", Map.of());
        Actor chair = actors.user(inst, Set.of(), false, null);
        Actor member = actors.user(inst, Set.of(), false, null);
        appoint(c, chair, "CHAIRPERSON");
        UUID seat = UUID.fromString(actors.body(appoint(c, member, "MEMBER")).get("membership").get("id").asText());
        String path = "/api/committees/{id}/members/{m}/role";

        // Only the CBM, with a reference, a valid and different role.
        Actor outsider = actors.login(actors.user(inst, Set.of(InstitutionRole.READ_ONLY), false, null));
        mvc.perform(actors.post_(outsider, Map.of("role", "VICE_CHAIRPERSON", "appointmentRef", "X"), path, c, seat))
                .andExpect(status().isForbidden());
        mvc.perform(actors.post_(cbm, Map.of("role", "VICE_CHAIRPERSON", "appointmentRef", " "), path, c, seat))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("committee.appointment_ref_required"));
        mvc.perform(actors.post_(cbm, Map.of("role", "BOSS", "appointmentRef", "X"), path, c, seat))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("committee.invalid_appointment"));
        mvc.perform(actors.post_(cbm, Map.of("role", "MEMBER", "appointmentRef", "X"), path, c, seat))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("committee.role_unchanged"));

        // A role another member holds is refused.
        mvc.perform(actors.post_(cbm, Map.of("role", "CHAIRPERSON", "appointmentRef", "X"), path, c, seat))
                .andExpect(status().is(422)).andExpect(jsonPath("$.code").value("composition.role_taken"));

        // The same seat takes the new role and keeps its term; the change is audited.
        JsonNode changed = actors.body(mvc.perform(actors.post_(cbm,
                Map.of("role", "VICE_CHAIRPERSON", "appointmentRef", "PTC/APPT/2026/07"), path, c, seat))
                .andExpect(status().isOk()).andReturn()).get("membership");
        assertThat(changed.get("id").asText()).isEqualTo(seat.toString());
        assertThat(changed.get("role").asText()).isEqualTo("VICE_CHAIRPERSON");
        assertThat(changed.get("appointmentRef").asText()).isEqualTo("PTC/APPT/2026/07");
        assertThat(changed.get("consecutiveTerm").asInt()).isEqualTo(1);
        assertThat(Owner.jdbc().queryForObject(
                "SELECT count(*) FROM audit_event WHERE action = 'CHANGE_ROLE' AND entity_id = ?", Integer.class, seat)).isEqualTo(1);
    }

    @Test
    void cbmGivesAUniqueNameAndSchedulesTheStart() throws Exception {
        mvc.perform(actors.post_(cbm, Map.of("name", "PTC A"), "/api/committees"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("committee.invalid"));

        // The CBM only schedules the start; the end, code and size follow.
        LocalDate start = Time.today().plusDays(10);
        UUID a = committee("x", Map.of("name", "PTC A", "periodStart", start.toString()));
        JsonNode detail = actors.body(mvc.perform(actors.get_(cbm, "/api/committees/{id}", a)).andReturn());
        assertThat(detail.get("code").asText()).isEqualTo("PTCA");
        assertThat(detail.get("size").asInt()).isEqualTo(5);
        assertThat(detail.get("currentPeriod").get("startsOn").asText()).isEqualTo(start.toString());
        assertThat(detail.get("currentPeriod").get("endsOn").asText()).isEqualTo(start.plusYears(3).minusDays(1).toString());

        // Seats appointed before a scheduled start begin with the period.
        Actor chair = actors.user(inst, Set.of(), false, null);
        JsonNode seat = actors.body(appoint(a, chair, "CHAIRPERSON")).get("membership");
        assertThat(seat.get("termStart").asText()).isEqualTo(start.toString());
        assertThat(seat.get("termEnd").asText()).isEqualTo(start.plusYears(3).minusDays(1).toString());

        assertThat(seat.get("appointmentRef").asText()).isEqualTo("PTC/APPT/2026/01");

        // Every seat cites its appointment reference.
        Actor early = actors.user(inst, Set.of(), false, null);
        mvc.perform(actors.post_(cbm, Map.of("userId", early.userId, "role", "MEMBER", "appointmentRef", "  "),
                        "/api/committees/{id}/members", a))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("committee.appointment_ref_required"));

        // A term starts within the period and always ends with it.
        MvcResult before = appointFrom(a, early, start.minusDays(1));
        assertThat(before.getResponse().getStatus()).isEqualTo(422);
        assertThat(actors.body(before).get("code").asText()).isEqualTo("committee.term_outside_period");
        assertThat(appointFrom(a, early, start.plusYears(3)).getResponse().getStatus()).isEqualTo(422);
        JsonNode later = actors.body(mvc.perform(actors.post_(cbm, Map.of("appointmentRef", "PTC/APPT/2026/01", "userId", early.userId, "role", "MEMBER",
                "termStart", start.plusDays(5).toString(), "termEnd", start.plusDays(30).toString()),
                "/api/committees/{id}/members", a)).andExpect(status().isOk()).andReturn()).get("membership");
        assertThat(later.get("termEnd").asText()).isEqualTo(start.plusYears(3).minusDays(1).toString());

        // Unique in the institution, ignoring case and spacing, dissolved committees included.
        mvc.perform(actors.post_(cbm, Map.of("name", "  ptc   a ", "periodStart", Time.today().toString()), "/api/committees"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("committee.name_taken"));
        Owner.jdbc().update("UPDATE committee SET status = 'DISSOLVED' WHERE id = ?", a);
        mvc.perform(actors.post_(cbm, Map.of("name", "PTC A", "periodStart", Time.today().toString()), "/api/committees"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("committee.name_taken"));

        // A further committee needs no extra input; a code clash gets a number.
        UUID b = committee("x", Map.of("name", "PTC-A"));
        assertThat(actors.body(mvc.perform(actors.get_(cbm, "/api/committees/{id}", b)).andReturn()).get("code").asText())
                .isEqualTo("PTCA2");
        mvc.perform(actors.put_(cbm, Map.of("name", "PTC a"), "/api/committees/{id}", b))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("committee.name_taken"));

        // Another institution may use the same name.
        UUID other = TestActors.newInstitution("CO");
        Actor otherCbm = actors.login(actors.user(other, Set.of(InstitutionRole.CBM), false, "CBM"));
        mvc.perform(actors.post_(otherCbm, Map.of("name", "PTC A", "periodStart", Time.today().toString()), "/api/committees"))
                .andExpect(status().isOk());
    }

    private MvcResult appointFrom(UUID committee, Actor who, LocalDate termStart) throws Exception {
        return mvc.perform(actors.post_(cbm, Map.of("appointmentRef", "PTC/APPT/2026/01", "userId", who.userId, "role", "MEMBER", "termStart", termStart.toString()),
                "/api/committees/{id}/members", committee)).andReturn();
    }

    private void newPeriod(UUID committee, LocalDate start) throws Exception {
        mvc.perform(actors.post_(cbm, Map.of("startsOn", start.toString()), "/api/committees/{id}/periods", committee))
                .andExpect(status().isOk());
    }

    @Test
    void article5AtMostHalfContinueAndTermsRenewOnce() throws Exception {
        LocalDate first = Time.today().minusYears(2);
        UUID c = committee("PTC-A", Map.of("periodStart", first.toString()));
        Actor a = actors.user(inst, Set.of(), false, null);
        Actor b = actors.user(inst, Set.of(), false, null);
        Actor d = actors.user(inst, Set.of(), false, null);
        for (Actor x : List.of(a, b, d)) {
            assertThat(appointFrom(c, x, first).getResponse().getStatus()).isEqualTo(200);
        }

        // Renewal: of 5 seats at most 2 may continue; the third is refused, a new person is not.
        newPeriod(c, Time.today());
        assertThat(appoint(c, a, "MEMBER").getResponse().getStatus()).isEqualTo(200);
        assertThat(appoint(c, b, "MEMBER").getResponse().getStatus()).isEqualTo(200);
        MvcResult third = appoint(c, d, "MEMBER");
        assertThat(third.getResponse().getStatus()).isEqualTo(422);
        JsonNode err = actors.body(third);
        assertThat(err.get("code").asText()).isEqualTo("composition.consecutive_terms_majority");
        assertThat(err.get("params").get("max").asInt()).isEqualTo(2);
        assertThat(appoint(c, actors.user(inst, Set.of(), false, null), "MEMBER").getResponse().getStatus()).isEqualTo(200);

        JsonNode carry = actors.body(mvc.perform(actors.get_(cbm, "/api/committees/{id}/composition", c)).andReturn())
                .get("carryOver");
        assertThat(carry.get("carriedOver").asInt()).isEqualTo(2);
        assertThat(carry.get("maxCarriedOver").asInt()).isEqualTo(2);
        assertThat(carry.get("minNew").asInt()).isEqualTo(3);

        // A term is renewable only once: a third consecutive term is refused.
        LocalDate p1 = Time.today().minusYears(4);
        UUID other = committee("PTC-B", Map.of("periodStart", p1.toString()));
        Actor x = actors.user(inst, Set.of(), false, null);
        assertThat(appointFrom(other, x, p1).getResponse().getStatus()).isEqualTo(200);
        newPeriod(other, Time.today().minusYears(2));
        assertThat(appointFrom(other, x, Time.today().minusYears(2)).getResponse().getStatus()).isEqualTo(200);
        newPeriod(other, Time.today());
        MvcResult again = appoint(other, x, "MEMBER");
        assertThat(again.getResponse().getStatus()).isEqualTo(422);
        assertThat(actors.body(again).get("code").asText()).isEqualTo("composition.term_limit_reached");
    }

    @Test
    void aPersonSitsOnOneCommitteeOnly() throws Exception {
        UUID a = committee("PTC-A", Map.of());
        UUID b = committee("PTC-B", Map.of());
        Actor person = actors.user(inst, Set.of(), false, null);
        assertThat(appoint(a, person, "MEMBER").getResponse().getStatus()).isEqualTo(200);
        MvcResult r = appoint(b, person, "CHAIRPERSON");
        assertThat(r.getResponse().getStatus()).isEqualTo(422);
        assertThat(actors.body(r).get("code").asText()).isEqualTo("composition.seat_limit");

        // The candidate list shows the seat elsewhere as the reason.
        JsonNode candidates = actors.body(mvc.perform(actors.get_(cbm, "/api/committees/{id}/candidates", b)).andReturn());
        JsonNode row = null;
        for (JsonNode c : candidates) {
            if (c.get("userId").asText().equals(person.userId.toString())) row = c;
        }
        assertThat(row).isNotNull();
        assertThat(row.get("eligible").asBoolean()).isFalse();
        assertThat(row.get("ineligibleReason").asText()).isEqualTo("composition.seat_limit");
        assertThat(row.get("otherCommittees").get(0).asText()).isEqualTo("Committee PTC-A");
    }

    @Test
    void projectStaffAreNotEligible() throws Exception {
        UUID c = committee("PTC-A", Map.of());
        Actor consultant = actors.user(inst, Set.of(InstitutionRole.REQUESTER), false, null);
        MvcResult r = appoint(c, consultant, "MEMBER");
        assertThat(r.getResponse().getStatus()).isEqualTo(422);
        assertThat(actors.body(r).get("code").asText()).isEqualTo("composition.project_staff");

        JsonNode candidates = actors.body(mvc.perform(actors.get_(cbm, "/api/committees/{id}/candidates", c)).andReturn());
        for (JsonNode row : candidates) {
            if (row.get("userId").asText().equals(consultant.userId.toString())) {
                assertThat(row.get("eligible").asBoolean()).isFalse();
                assertThat(row.get("ineligibleReason").asText()).isEqualTo("composition.project_staff");
            }
        }
    }

    @Test
    void severalPeopleAreAppointedAtOnceWithOneStart() throws Exception {
        LocalDate start = Time.today().plusDays(3);
        UUID c = committee("PTC-A", Map.of("periodStart", Time.today().toString()));
        Actor chair = actors.user(inst, Set.of(), false, null);
        Actor sec = actors.user(inst, Set.of(), true, null);
        Actor member = actors.user(inst, Set.of(), false, null);

        // All or none: one missing reference appoints nobody.
        mvc.perform(actors.post_(cbm, Map.of("termStart", start.toString(), "appointments", List.of(
                        Map.of("userId", chair.userId, "role", "CHAIRPERSON", "appointmentRef", "PTC/APPT/2026/01"),
                        Map.of("userId", sec.userId, "role", "SECRETARY"))),
                        "/api/committees/{id}/members/batch", c))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("committee.appointment_ref_required"));
        assertThat(actors.body(mvc.perform(actors.get_(cbm, "/api/committees/{id}", c)).andReturn()).get("members")).isEmpty();

        JsonNode res = actors.body(mvc.perform(actors.post_(cbm, Map.of("termStart", start.toString(), "appointments", List.of(
                        Map.of("userId", chair.userId, "role", "CHAIRPERSON", "appointmentRef", "PTC/APPT/2026/01"),
                        Map.of("userId", sec.userId, "role", "SECRETARY", "appointmentRef", "PTC/APPT/2026/02"),
                        Map.of("userId", member.userId, "role", "MEMBER", "appointmentRef", "PTC/APPT/2026/03", "termStart", "2020-01-01"))),
                        "/api/committees/{id}/members/batch", c))
                .andExpect(status().isOk()).andReturn());
        JsonNode appointed = res.get("appointed");
        assertThat(appointed).hasSize(3);
        for (JsonNode m : appointed) {
            assertThat(m.get("termStart").asText()).isEqualTo(start.toString());
        }
        assertThat(appointed.get(1).get("appointmentRef").asText()).isEqualTo("PTC/APPT/2026/02");

        // Composition is judged on the whole selection: two Chairpersons are refused.
        Actor a1 = actors.user(inst, Set.of(), false, null);
        Actor a2 = actors.user(inst, Set.of(), false, null);
        UUID d = committee("PTC-D", Map.of());
        mvc.perform(actors.post_(cbm, Map.of("termStart", Time.today().toString(), "appointments", List.of(
                        Map.of("userId", a1.userId, "role", "CHAIRPERSON", "appointmentRef", "R1"),
                        Map.of("userId", a2.userId, "role", "CHAIRPERSON", "appointmentRef", "R2"))),
                        "/api/committees/{id}/members/batch", d))
                .andExpect(status().isUnprocessableEntity());
    }

    @Test
    void cbmAndExcludedOfficesAreBarred() throws Exception {
        UUID c = committee("PTC-A", Map.of());
        MvcResult r = appoint(c, cbm, "MEMBER");
        assertThat(r.getResponse().getStatus()).isEqualTo(422);
        assertThat(actors.body(r).get("code").asText()).isEqualTo("composition.cbm_cannot_be_member");

        Actor auditor = actors.user(inst, Set.of(), false, "INTERNAL_AUDITOR");
        r = appoint(c, auditor, "MEMBER");
        assertThat(r.getResponse().getStatus()).isEqualTo(422);
        assertThat(actors.body(r).get("code").asText()).isEqualTo("composition.excluded_office");

        // The candidates list explains ineligibility up front.
        JsonNode candidates = actors.body(mvc.perform(actors.get_(cbm, "/api/committees/{id}/candidates", c)).andReturn());
        for (JsonNode n : candidates) {
            if (n.get("userId").asText().equals(auditor.userId.toString())) {
                assertThat(n.get("eligible").asBoolean()).isFalse();
                assertThat(n.get("ineligibleReason").asText()).isEqualTo("composition.excluded_office");
            }
        }
    }

    @Test
    void procurementOfficersMustNotFormAMajority() throws Exception {
        UUID c = committee("PTC-A", Map.of());
        assertThat(appoint(c, actors.user(inst, Set.of(), true, null), "SECRETARY").getResponse().getStatus()).isEqualTo(200);
        assertThat(appoint(c, actors.user(inst, Set.of(), true, null), "MEMBER").getResponse().getStatus()).isEqualTo(200);
        MvcResult r = appoint(c, actors.user(inst, Set.of(), true, null), "MEMBER");
        assertThat(r.getResponse().getStatus()).isEqualTo(422);
        JsonNode err = actors.body(r);
        assertThat(err.get("code").asText()).isEqualTo("composition.procurement_officer_majority");
        assertThat(err.get("params").get("procurementOfficers").asInt()).isEqualTo(3);
        assertThat(err.get("params").get("max").asInt()).isEqualTo(2);

        // Officer roles are unique.
        r = appoint(c, actors.user(inst, Set.of(), false, null), "SECRETARY");
        assertThat(actors.body(r).get("code").asText()).isEqualTo("composition.role_taken");
    }

    @Test
    void appointmentRevokesTheMembersCurrentToken() throws Exception {
        UUID c = committee("PTC-A", Map.of());
        Actor member = actors.login(actors.user(inst, Set.of(), false, null));
        mvc.perform(actors.get_(member, "/api/me")).andExpect(status().isOk());
        assertThat(appoint(c, member, "MEMBER").getResponse().getStatus()).isEqualTo(200);
        mvc.perform(actors.get_(member, "/api/me")).andExpect(status().isUnauthorized());
        actors.login(member);
        mvc.perform(actors.get_(member, "/api/me")).andExpect(status().isOk())
                .andExpect(jsonPath("$.committees[0].role").value("MEMBER"));
    }

    @Test
    void wholesaleReplacementNeedsSoundReasons() throws Exception {
        UUID c = committee("PTC-A", Map.of());
        appoint(c, actors.user(inst, Set.of(), false, null), "CHAIRPERSON");
        appoint(c, actors.user(inst, Set.of(), true, null), "SECRETARY");
        Actor newChair = actors.user(inst, Set.of(), false, null);

        mvc.perform(actors.post_(cbm, Map.of("scope", "ALL", "reason", "short"), "/api/committees/{id}/replacements", c))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("committee.replacement_reason_required"));

        JsonNode res = actors.body(mvc.perform(actors.post_(cbm, Map.of(
                "scope", "ALL",
                "reason", "Audit report found the committee failed to meet for six months",
                "appointments", List.of(Map.of("appointmentRef", "PTC/APPT/2026/01", "userId", newChair.userId, "role", "CHAIRPERSON"))),
                "/api/committees/{id}/replacements", c)).andExpect(status().isOk()).andReturn());
        assertThat(res.has("regulatorTask")).isFalse();

        JsonNode detail = actors.body(mvc.perform(actors.get_(cbm, "/api/committees/{id}", c)).andReturn());
        assertThat(detail.get("members")).hasSize(2);
    }

    @Test
    void periodsEndAutomaticallyAndFollowEachAppointment() throws Exception {
        String today = Time.today().toString();
        String firstStart = Time.today().minusYears(2).toString();
        String firstEnd = Time.today().minusYears(2).plusMonths(36).minusDays(1).toString();
        UUID c = committee("PTC-A", Map.of("periodStart", firstStart));
        JsonNode first = actors.body(mvc.perform(actors.get_(cbm, "/api/committees/{id}", c)).andReturn()).get("currentPeriod");
        assertThat(first.get("endsOn").asText()).isEqualTo(firstEnd);

        // Seats end with the period they start in.
        Actor chair = actors.user(inst, Set.of(), false, null);
        Actor secretary = actors.user(inst, Set.of(), true, null);
        assertThat(actors.body(appoint(c, chair, "CHAIRPERSON")).get("membership").get("termEnd").asText()).isEqualTo(firstEnd);
        appoint(c, secretary, "SECRETARY");

        // Replacing all members appoints the committee again from today; the Secretary stays.
        Actor newChair = actors.user(inst, Set.of(), false, null);
        JsonNode res = actors.body(mvc.perform(actors.post_(cbm, Map.of("scope", "ALL",
                "reason", "The committee's mandate was withdrawn by the accounting officer",
                "appointments", List.of(Map.of("appointmentRef", "PTC/APPT/2026/01", "userId", newChair.userId, "role", "CHAIRPERSON"))),
                "/api/committees/{id}/replacements", c)).andExpect(status().isOk()).andReturn());
        String secondEnd = res.get("period").get("endsOn").asText();
        assertThat(res.get("period").get("startsOn").asText()).isEqualTo(today);
        assertThat(secondEnd).isEqualTo(Time.today().plusMonths(36).minusDays(1).toString());
        assertThat(res.get("appointed").get(0).get("termEnd").asText()).isEqualTo(secondEnd);

        JsonNode detail = actors.body(mvc.perform(actors.get_(cbm, "/api/committees/{id}", c)).andReturn());
        assertThat(detail.get("name").asText()).isEqualTo("Committee PTC-A");
        assertThat(detail.get("periods")).hasSize(2);
        assertThat(detail.get("periods").get(1).get("closedOn").asText()).isEqualTo(Time.today().minusDays(1).toString());
        JsonNode members = detail.get("members");
        assertThat(members).hasSize(2);
        JsonNode sec = members.get(1);
        assertThat(sec.get("role").asText()).isEqualTo("SECRETARY");
        assertThat(sec.get("userId").asText()).isEqualTo(secretary.userId.toString());
        assertThat(sec.get("termEnd").asText()).isEqualTo(secondEnd);

        // A member of the past committee may join the next one.
        assertThat(appoint(c, chair, "MEMBER").getResponse().getStatus()).isEqualTo(200);

        mvc.perform(actors.post_(cbm, Map.of(), "/api/committees/{id}/periods", c))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("committee.period_start_required"));
        mvc.perform(actors.post_(cbm, Map.of("startsOn", Time.today().plusDays(5).toString()), "/api/committees/{id}/periods", c))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("committee.period_future"));
        mvc.perform(actors.post_(cbm, Map.of("startsOn", today), "/api/committees/{id}/periods", c))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("committee.period_overlap"));
        Actor officer = actors.login(actors.user(inst, Set.of(), true, null));
        mvc.perform(actors.post_(officer, Map.of(), "/api/committees/{id}/periods", c)).andExpect(status().isForbidden());
    }

    @Test
    void onlyTheCbmConstitutesCommittees() throws Exception {
        Actor admin = actors.login(actors.user(inst, Set.of(InstitutionRole.INSTITUTION_ADMIN), false, null));
        mvc.perform(actors.post_(admin, Map.of("name", "X", "periodStart", Time.today().toString()), "/api/committees"))
                .andExpect(status().isForbidden());
    }
}
