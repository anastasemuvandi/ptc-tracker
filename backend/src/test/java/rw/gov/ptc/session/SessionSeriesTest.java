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
import rw.gov.ptc.common.Time;
import rw.gov.ptc.support.IntegrationTest;
import rw.gov.ptc.support.Owner;
import rw.gov.ptc.support.TestBeans;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The Chairperson (or the Secretary) plans ordinary sessions as a series of weekdays over a date range; holidays are skipped. */
@AutoConfigureMockMvc
class SessionSeriesTest extends IntegrationTest {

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

    private static Map<String, Object> series(UUID committee, LocalDate from, LocalDate to, List<String> days) {
        Map<String, Object> m = new HashMap<>();
        m.put("committeeId", committee);
        m.put("weekdays", days);
        m.put("from", from.toString());
        m.put("to", to.toString());
        m.put("time", "10:00");
        m.put("location", "Board room");
        return m;
    }

    @Test
    void chairpersonSchedulesASeriesSkippingHolidays() throws Exception {
        actors = new TestActors(mvc, json, identity, mailer);
        UUID inst = TestActors.newInstitution("SR");
        Actor cbm = actors.login(actors.user(inst, Set.of(InstitutionRole.CBM), false, null));
        UUID committee = UUID.fromString(call(actors.post_(cbm, actors.committee(cbm, "PTC S", Time.today()),
                "/api/committees")).get("id").asText());
        Actor chair = actors.user(inst, Set.of(), false, null);
        Actor vice = actors.user(inst, Set.of(), false, null);
        Actor sec = actors.user(inst, Set.of(), true, null);
        call(actors.post_(cbm, Map.of("appointmentRef", "PTC/APPT/2026/01", "userId", chair.userId, "role", "CHAIRPERSON"), "/api/committees/{id}/members", committee));
        call(actors.post_(cbm, Map.of("appointmentRef", "PTC/APPT/2026/01", "userId", vice.userId, "role", "VICE_CHAIRPERSON"), "/api/committees/{id}/members", committee));
        call(actors.post_(cbm, Map.of("appointmentRef", "PTC/APPT/2026/01", "userId", sec.userId, "role", "SECRETARY"), "/api/committees/{id}/members", committee));
        actors.login(chair);
        actors.login(vice);
        actors.login(sec);

        // Two weeks of Mondays and Wednesdays, well outside the notice period.
        LocalDate from = Time.today().plusDays(21).with(TemporalAdjusters.nextOrSame(DayOfWeek.MONDAY));
        LocalDate to = from.plusDays(13);
        LocalDate holiday = from.plusDays(9); // the second Wednesday
        Owner.jdbc().update("UPDATE institution SET holiday_override = true WHERE id = ?", inst);
        Owner.jdbc().update("INSERT INTO holiday (institution_id, holiday_date, name, kind) VALUES (?, ?, 'Staff retreat', 'ADD')",
                inst, holiday);
        Map<String, Object> body = series(committee, from, to, List.of("MONDAY", "WEDNESDAY"));

        // The Chairperson, or the officer they delegate to.
        mvc.perform(actors.post_(vice, body, "/api/sessions/series/preview"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("committee.acting_chair_required"));
        actors.delegate(chair, committee, vice);
        call(actors.post_(vice, body, "/api/sessions/series/preview"));
        mvc.perform(actors.post_(sec, body, "/api/sessions/series/preview")).andExpect(status().isForbidden());

        JsonNode preview = call(actors.post_(chair, body, "/api/sessions/series/preview"));
        List<String> skipped = new ArrayList<>();
        preview.get("skipped").forEach(d -> skipped.add(d.asText()));
        assertThat(skipped).contains(holiday.toString());
        assertThat(preview.get("sessions").size() + skipped.size()).isEqualTo(4);
        assertThat(call(actors.get_(chair, "/api/sessions?committeeId=" + committee))).isEmpty();

        JsonNode created = call(actors.post_(chair, body, "/api/sessions/series"));
        assertThat(created.get("sessions").size()).isEqualTo(preview.get("sessions").size());
        JsonNode list = call(actors.get_(chair, "/api/sessions?committeeId=" + committee));
        assertThat(list.size()).isEqualTo(preview.get("sessions").size());
        for (JsonNode s : list) {
            assertThat(s.get("kind").asText()).isEqualTo("ORDINARY");
            assertThat(s.get("location").asText()).isEqualTo("Board room");
            assertThat(s.get("shortNotice").asBoolean()).isFalse();
            assertThat(Time.localDate(java.time.Instant.parse(s.get("scheduledAt").asText()))).isNotEqualTo(holiday);
        }

        // Rules on the range.
        mvc.perform(actors.post_(chair, series(committee, from, to, List.of()), "/api/sessions/series"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("series.weekdays_required"));
        mvc.perform(actors.post_(chair, series(committee, to, from, List.of("MONDAY")), "/api/sessions/series"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("series.invalid_range"));
        mvc.perform(actors.post_(chair, series(committee, from, from.plusMonths(13), List.of("MONDAY")), "/api/sessions/series"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("series.too_long"))
                .andExpect(jsonPath("$.params.maxMonths").value(12));
        mvc.perform(actors.post_(chair, series(committee, holiday, holiday, List.of("WEDNESDAY")), "/api/sessions/series"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("series.empty"));
        // A series starting tomorrow is inside the notice period: the reason is asked for once.
        LocalDate soon = Time.today().plusDays(1);
        mvc.perform(actors.post_(chair, series(committee, soon, soon.plusDays(6), List.of("MONDAY", "TUESDAY", "WEDNESDAY", "THURSDAY", "FRIDAY")),
                        "/api/sessions/series"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("session.short_notice_reason_required"));
        assertThat(call(actors.get_(chair, "/api/sessions?committeeId=" + committee)).size()).isEqualTo(list.size());

        // The committee meets within its period; after it, the next committee of the name does.
        java.time.Instant afterPeriod = Time.today().plusYears(3).atTime(9, 0).atZone(java.time.ZoneId.of("Africa/Kigali")).toInstant();
        mvc.perform(actors.post_(chair, Map.of("committeeId", committee, "kind", "ORDINARY", "scheduledAt", afterPeriod.toString()),
                        "/api/sessions"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("session.outside_period"));
    }
}
