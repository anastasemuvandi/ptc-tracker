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
import rw.gov.ptc.committee.service.CommitteeService;
import rw.gov.ptc.tenancy.TenantContext;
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

    @Autowired
    CommitteeService committees;

    TestActors actors;
    UUID inst;
    Actor cbm;

    @BeforeEach
    void setUp() throws Exception {
        actors = new TestActors(mvc, json, identity, mailer);
        inst = TestActors.newInstitution("CC");
        cbm = actors.login(actors.user(inst, Set.of(InstitutionRole.CBM), false, "CBM"));
    }

    /** A committee from the name "Committee <code>" (or extra.name), starting today unless extra.periodStart. */
    private UUID committee(String code, Map<String, Object> extra) throws Exception {
        String name = (String) extra.getOrDefault("name", "Committee " + code);
        Object start = extra.getOrDefault("periodStart", Time.today().toString());
        MvcResult r = mvc.perform(actors.post_(cbm, actors.committee(cbm, name, start), "/api/committees"))
                .andExpect(status().isOk()).andReturn();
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

        // Only the CBM, with a valid and different role.
        Actor outsider = actors.login(actors.user(inst, Set.of(InstitutionRole.READ_ONLY), false, null));
        mvc.perform(actors.post_(outsider, Map.of("role", "VICE_CHAIRPERSON"), path, c, seat))
                .andExpect(status().isForbidden());
        mvc.perform(actors.post_(cbm, Map.of("role", "BOSS"), path, c, seat))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("committee.invalid_appointment"));
        mvc.perform(actors.post_(cbm, Map.of("role", "MEMBER"), path, c, seat))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("committee.role_unchanged"));

        // A role another member holds is refused.
        mvc.perform(actors.post_(cbm, Map.of("role", "CHAIRPERSON"), path, c, seat))
                .andExpect(status().is(422)).andExpect(jsonPath("$.code").value("composition.role_taken"));

        // The same seat takes the new role and keeps its term; the change is audited.
        JsonNode changed = actors.body(mvc.perform(actors.post_(cbm,
                Map.of("role", "VICE_CHAIRPERSON"), path, c, seat))
                .andExpect(status().isOk()).andReturn()).get("membership");
        assertThat(changed.get("id").asText()).isEqualTo(seat.toString());
        assertThat(changed.get("role").asText()).isEqualTo("VICE_CHAIRPERSON");
        assertThat(changed.get("appointmentRef").asText()).isEqualTo("PTC/APPT/2026/01");
        assertThat(changed.get("consecutiveTerm").asInt()).isEqualTo(1);
        assertThat(Owner.jdbc().queryForObject(
                "SELECT count(*) FROM audit_event WHERE action = 'CHANGE_ROLE' AND entity_id = ?", Integer.class, seat)).isEqualTo(1);
    }

    @Test
    void cbmKeepsCommitteeNamesAndSchedulesTheStart() throws Exception {
        // Names are kept in Settings, unique in the institution ignoring case and spacing.
        UUID ptcA = actors.committeeName(cbm, "PTC A");
        mvc.perform(actors.post_(cbm, Map.of("name", "  ptc   a "), "/api/committee-names"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("committee_name.taken"));
        mvc.perform(actors.post_(cbm, Map.of("name", " "), "/api/committee-names"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("committee_name.required"));
        // A code clash gets a number.
        UUID dashed = actors.committeeName(cbm, "PTC-A");
        Actor officer = actors.login(actors.user(inst, Set.of(), true, null));
        mvc.perform(actors.post_(officer, Map.of("name", "PTC Z"), "/api/committee-names")).andExpect(status().isForbidden());

        mvc.perform(actors.post_(cbm, Map.of("nameId", ptcA.toString()), "/api/committees"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("committee.invalid"));

        // The CBM picks a name and schedules the start; the end, code and size follow.
        LocalDate start = Time.today().plusDays(10);
        UUID a = committee("x", Map.of("name", "PTC A", "periodStart", start.toString()));
        JsonNode detail = actors.body(mvc.perform(actors.get_(cbm, "/api/committees/{id}", a)).andReturn());
        assertThat(detail.get("name").asText()).isEqualTo("PTC A");
        assertThat(detail.get("nameId").asText()).isEqualTo(ptcA.toString());
        assertThat(detail.get("code").asText()).isEqualTo("PTCA");
        assertThat(detail.get("size").asInt()).isEqualTo(5);
        LocalDate end = start.plusYears(3).minusDays(1);
        assertThat(detail.get("currentPeriod").get("startsOn").asText()).isEqualTo(start.toString());
        assertThat(detail.get("currentPeriod").get("endsOn").asText()).isEqualTo(end.toString());
        UUID b = committee("x", Map.of("name", "PTC-A"));
        assertThat(actors.body(mvc.perform(actors.get_(cbm, "/api/committees/{id}", b)).andReturn()).get("code").asText())
                .isEqualTo("PTCA2");

        // Seats appointed before a scheduled start begin with the period.
        Actor chair = actors.user(inst, Set.of(), false, null);
        JsonNode seat = actors.body(appoint(a, chair, "CHAIRPERSON")).get("membership");
        assertThat(seat.get("termStart").asText()).isEqualTo(start.toString());
        assertThat(seat.get("termEnd").asText()).isEqualTo(end.toString());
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
        assertThat(later.get("termEnd").asText()).isEqualTo(end.toString());

        // Committees of one name never overlap: the next starts after the current one ends.
        MvcResult overlap = mvc.perform(actors.post_(cbm, actors.committee(cbm, "PTC A", end), "/api/committees")).andReturn();
        assertThat(overlap.getResponse().getStatus()).isEqualTo(422);
        JsonNode err = actors.body(overlap);
        assertThat(err.get("code").asText()).isEqualTo("committee.period_overlap");
        assertThat(err.get("params").get("earliestStart").asText()).isEqualTo(end.plusDays(1).toString());
        UUID next = committee("x", Map.of("name", "PTC A", "periodStart", end.plusDays(1).toString()));
        JsonNode nextDetail = actors.body(mvc.perform(actors.get_(cbm, "/api/committees/{id}", next)).andReturn());
        assertThat(nextDetail.get("code").asText()).as("the committees of a name share its code").isEqualTo("PTCA");
        assertThat(nextDetail.get("status").asText()).isEqualTo("ACTIVE");

        // Correcting a name renames its committees; codes stay. A used name cannot be deleted.
        mvc.perform(actors.put_(cbm, Map.of("name", "PTC Alpha"), "/api/committee-names/{id}", ptcA)).andExpect(status().isOk());
        JsonNode renamed = actors.body(mvc.perform(actors.get_(cbm, "/api/committees/{id}", a)).andReturn());
        assertThat(renamed.get("name").asText()).isEqualTo("PTC Alpha");
        assertThat(renamed.get("code").asText()).isEqualTo("PTCA");
        mvc.perform(actors.delete_(cbm, "/api/committee-names/{id}", ptcA))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("committee_name.in_use"));
        UUID unused = actors.committeeName(cbm, "PTC Unused");
        mvc.perform(actors.delete_(cbm, "/api/committee-names/{id}", unused)).andExpect(status().isNoContent());
        JsonNode names = actors.body(mvc.perform(actors.get_(cbm, "/api/committee-names")).andReturn());
        assertThat(names).hasSize(2);
        assertThat(names.get(0).get("committees")).hasSize(2);
        assertThat(dashed).isNotNull();

        // Another institution may use the same name.
        UUID other = TestActors.newInstitution("CO");
        Actor otherCbm = actors.login(actors.user(other, Set.of(InstitutionRole.CBM), false, "CBM"));
        mvc.perform(actors.post_(otherCbm, actors.committee(otherCbm, "PTC A", Time.today()), "/api/committees"))
                .andExpect(status().isOk());
    }

    private MvcResult appointFrom(UUID committee, Actor who, LocalDate termStart) throws Exception {
        return mvc.perform(actors.post_(cbm, Map.of("appointmentRef", "PTC/APPT/2026/01", "userId", who.userId, "role", "MEMBER", "termStart", termStart.toString()),
                "/api/committees/{id}/members", committee)).andReturn();
    }

    @Test
    void article5AtMostHalfContinueAndTermsRenewOnce() throws Exception {
        // The next committee of a name follows the one whose period ends yesterday.
        LocalDate first = Time.today().minusYears(3);
        UUID c = committee("PTC-A", Map.of("periodStart", first.toString()));
        Actor a = actors.user(inst, Set.of(), false, null);
        Actor b = actors.user(inst, Set.of(), false, null);
        Actor d = actors.user(inst, Set.of(), false, null);
        for (Actor x : List.of(a, b, d)) {
            assertThat(appointFrom(c, x, first).getResponse().getStatus()).isEqualTo(200);
        }

        // Renewal: of 5 seats at most 2 may continue; the third is refused, a new person is not.
        // Their seats on the committee running out do not count against the one-seat rule.
        UUID next = committee("PTC-A", Map.of("periodStart", Time.today().toString()));
        assertThat(appoint(next, a, "MEMBER").getResponse().getStatus()).isEqualTo(200);
        assertThat(appoint(next, b, "MEMBER").getResponse().getStatus()).isEqualTo(200);
        MvcResult third = appoint(next, d, "MEMBER");
        assertThat(third.getResponse().getStatus()).isEqualTo(422);
        JsonNode err = actors.body(third);
        assertThat(err.get("code").asText()).isEqualTo("composition.consecutive_terms_majority");
        assertThat(err.get("params").get("max").asInt()).isEqualTo(2);
        assertThat(appoint(next, actors.user(inst, Set.of(), false, null), "MEMBER").getResponse().getStatus()).isEqualTo(200);

        JsonNode carry = actors.body(mvc.perform(actors.get_(cbm, "/api/committees/{id}/composition", next)).andReturn())
                .get("carryOver");
        assertThat(carry.get("carriedOver").asInt()).isEqualTo(2);
        assertThat(carry.get("maxCarriedOver").asInt()).isEqualTo(2);
        assertThat(carry.get("minNew").asInt()).isEqualTo(3);

        // A term is renewable only once: a third consecutive term on the same name is refused.
        LocalDate p1 = Time.today().minusYears(6);
        UUID b1 = committee("PTC-B", Map.of("periodStart", p1.toString()));
        Actor x = actors.user(inst, Set.of(), false, null);
        assertThat(appointFrom(b1, x, p1).getResponse().getStatus()).isEqualTo(200);
        UUID b2 = committee("PTC-B", Map.of("periodStart", Time.today().minusYears(3).toString()));
        assertThat(appointFrom(b2, x, Time.today().minusYears(3)).getResponse().getStatus()).isEqualTo(200);
        UUID b3 = committee("PTC-B", Map.of("periodStart", Time.today().toString()));
        MvcResult again = appoint(b3, x, "MEMBER");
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
    void theNextCommitteeOfANameTakesOverWhenAPeriodEnds() throws Exception {
        // A committee whose period ended yesterday, with seats and an open file.
        LocalDate firstStart = Time.today().minusYears(3);
        UUID c = committee("PTC-A", Map.of("periodStart", firstStart.toString()));
        Actor chair = actors.user(inst, Set.of(), false, null);
        Actor secretary = actors.user(inst, Set.of(), true, null);
        assertThat(appointFrom(c, chair, firstStart).getResponse().getStatus()).isEqualTo(200);
        assertThat(actors.body(mvc.perform(actors.post_(cbm, Map.of("appointmentRef", "PTC/APPT/2023/02", "userId", secretary.userId,
                "role", "SECRETARY", "termStart", firstStart.toString()), "/api/committees/{id}/members", c)).andReturn())
                .get("membership").get("termEnd").asText()).isEqualTo(Time.today().minusDays(1).toString());
        UUID file = rw.gov.ptc.common.Ids.newId();
        Owner.jdbc().update("""
                INSERT INTO proc_file (id, institution_id, committee_id, file_number, item_type, title, date_received)
                VALUES (?, ?, ?, ?, 'B', 'ToR review', current_date - 30)
                """, file, inst, c, "F-" + inst.toString().substring(30) + "/0001");

        UUID next = committee("PTC-A", Map.of("periodStart", Time.today().toString()));

        // The daily job ends it; the next committee takes over the Secretary and the open file.
        TenantContext.runAs(new TenantContext.Scope(inst, null, false), () ->
                assertThat(committees.endExpiredPeriods(Time.today())).isEqualTo(1));
        JsonNode ended = actors.body(mvc.perform(actors.get_(cbm, "/api/committees/{id}", c)).andReturn());
        assertThat(ended.get("status").asText()).isEqualTo("ENDED");
        assertThat(ended.get("members")).isEmpty();
        JsonNode members = actors.body(mvc.perform(actors.get_(cbm, "/api/committees/{id}", next)).andReturn()).get("members");
        assertThat(members).hasSize(1);
        assertThat(members.get(0).get("role").asText()).isEqualTo("SECRETARY");
        assertThat(members.get(0).get("userId").asText()).isEqualTo(secretary.userId.toString());
        assertThat(members.get(0).get("termStart").asText()).isEqualTo(Time.today().toString());
        assertThat(members.get(0).get("appointmentRef").asText()).isEqualTo("PTC/APPT/2023/02");
        assertThat(Owner.jdbc().queryForObject("SELECT committee_id FROM proc_file WHERE id = ?", UUID.class, file)).isEqualTo(next);
        assertThat(Owner.jdbc().queryForObject("SELECT count(*) FROM file_reassignment WHERE file_id = ? AND to_committee_id = ?",
                Integer.class, file, next)).isEqualTo(1);
        // Run again: nothing left to end. An ended committee takes no appointments.
        TenantContext.runAs(new TenantContext.Scope(inst, null, false), () ->
                assertThat(committees.endExpiredPeriods(Time.today())).isZero());
        assertThat(actors.body(appoint(c, chair, "MEMBER")).get("code").asText()).isEqualTo("committee.inactive");

        // A past member may join the next committee.
        assertThat(appoint(next, chair, "MEMBER").getResponse().getStatus()).isEqualTo(200);

        // Created after the previous one has ended, the next committee takes over at once.
        LocalDate bStart = Time.today().minusYears(3).minusDays(10);
        UUID b1 = committee("PTC-B", Map.of("periodStart", bStart.toString()));
        Actor bSecretary = actors.user(inst, Set.of(), true, null);
        assertThat(appointFrom(b1, bSecretary, bStart).getResponse().getStatus()).isEqualTo(200);
        Owner.jdbc().update("UPDATE committee_membership SET role = 'SECRETARY' WHERE committee_id = ?", b1);
        TenantContext.runAs(new TenantContext.Scope(inst, null, false), () -> committees.endExpiredPeriods(Time.today()));
        UUID b2 = committee("PTC-B", Map.of("periodStart", Time.today().toString()));
        JsonNode bMembers = actors.body(mvc.perform(actors.get_(cbm, "/api/committees/{id}", b2)).andReturn()).get("members");
        assertThat(bMembers).hasSize(1);
        assertThat(bMembers.get(0).get("userId").asText()).isEqualTo(bSecretary.userId.toString());
    }

    @Test
    void onlyTheCbmConstitutesCommittees() throws Exception {
        Actor admin = actors.login(actors.user(inst, Set.of(InstitutionRole.INSTITUTION_ADMIN), false, null));
        mvc.perform(actors.post_(admin, actors.committee(cbm, "X", Time.today()), "/api/committees"))
                .andExpect(status().isForbidden());
        mvc.perform(actors.post_(admin, Map.of("name", "Y"), "/api/committee-names")).andExpect(status().isForbidden());
    }
}
