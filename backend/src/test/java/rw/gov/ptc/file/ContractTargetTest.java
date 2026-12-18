package rw.gov.ptc.file;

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

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** An amendment or extension is targeted before the contract ends, or flagged urgent when too little time is left. */
@AutoConfigureMockMvc
class ContractTargetTest extends IntegrationTest {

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

    private UUID contract(UUID inst, LocalDate end) {
        UUID id = Ids.newId();
        Owner.jdbc().update("""
                INSERT INTO contract (id, institution_id, contract_ref, title, procurement_type, currency, original_value,
                                      original_completion_date, current_completion_date)
                VALUES (?, ?, ?, 'Works', 'WORKS', 'RWF', 100000000.00, ?, ?)
                """, id, inst, "CT-" + id.toString().substring(28), end, end);
        return id;
    }

    @Test
    void amendmentTargetsStayBeforeTheContractEnds() throws Exception {
        actors = new TestActors(mvc, json, identity, mailer);
        UUID inst = TestActors.newInstitution("CT");
        Actor cbm = actors.login(actors.user(inst, Set.of(InstitutionRole.CBM), false, null));
        UUID committee = UUID.fromString(call(actors.post_(cbm, actors.committee(cbm, "PTC T", Time.today()),
                "/api/committees")).get("id").asText());
        Actor chair = actors.user(inst, Set.of(), false, null);
        call(actors.post_(cbm, Map.of("appointmentRef", "PTC/APPT/2026/07", "userId", chair.userId, "role", "CHAIRPERSON"),
                "/api/committees/{id}/members", committee));
        actors.login(chair);
        LocalDate today = Time.today();

        // ---- plenty of time: never beyond the end less 5 working days
        LocalDate end = today.plusDays(60);
        UUID roomy = contract(inst, end);
        JsonNode preview = call(actors.get_(chair, "/api/files/contract-target?itemType=C&contractId={c}&dateReceived={d}",
                roomy, today));
        assertThat(preview.get("urgent").asBoolean()).isFalse();
        assertThat(preview.get("marginDays").asInt()).isEqualTo(5);
        LocalDate max = LocalDate.parse(preview.get("maxTarget").asText());
        assertThat(max).isBefore(end.minusDays(4)).isAfter(end.minusDays(30));
        assertThat(max.getDayOfWeek()).isNotIn(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY);
        assertThat(LocalDate.parse(preview.get("defaultTarget").asText())).isBeforeOrEqualTo(max);
        mvc.perform(actors.post_(chair, Map.of("committeeId", committee, "itemType", "C", "title", "Addendum 1",
                        "contractId", roomy, "targetDate", max.plusDays(1).toString()), "/api/files"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("file.target_after_contract"))
                .andExpect(jsonPath("$.params.max").value(max.toString()));
        JsonNode file = call(actors.post_(chair, Map.of("committeeId", committee, "itemType", "C", "title", "Addendum 1",
                "contractId", roomy, "targetDate", max.toString()), "/api/files"));
        assertThat(file.get("targetDate").asText()).isEqualTo(max.toString());
        assertThat(call(actors.get_(chair, "/api/files/{id}", file.get("id").asText())).get("urgent").asBoolean()).isFalse();
        // Changing it later needs a reason, and follows the same limit.
        String fid = file.get("id").asText();
        long version = file.get("version").asLong();
        mvc.perform(actors.put_(chair, Map.of("targetDate", max.minusDays(1).toString(), "version", version), "/api/files/{id}", fid))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("file.target_reason_required"));
        mvc.perform(actors.post_(chair, Map.of("targetDate", max.minusDays(1).toString(), "reason", " ", "version", version),
                        "/api/files/{id}/target", fid))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("file.target_reason_required"));
        mvc.perform(actors.post_(chair, Map.of("targetDate", end.toString(), "reason", "More time", "version", version),
                        "/api/files/{id}/target", fid))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("file.target_after_contract"));
        call(actors.post_(chair, Map.of("targetDate", max.minusDays(1).toString(), "reason", "Earlier session", "version", version),
                "/api/files/{id}/target", fid));
        JsonNode changed = call(actors.get_(chair, "/api/files/{id}", fid));
        assertThat(changed.get("file").get("targetDate").asText()).isEqualTo(max.minusDays(1).toString());
        assertThat(changed.get("targetChanges")).hasSize(1);
        assertThat(changed.get("targetChanges").get(0).get("fromDate").asText()).isEqualTo(max.toString());
        assertThat(changed.get("targetChanges").get(0).get("reason").asText()).isEqualTo("Earlier session");

        // ---- the contract ends in 2 days: the target is the end date, and the file is urgent
        LocalDate soon = today.plusDays(2);
        UUID tight = contract(inst, soon);
        JsonNode urgent = call(actors.post_(chair, Map.of("committeeId", committee, "itemType", "C", "title", "Addendum 2",
                "contractId", tight), "/api/files"));
        assertThat(urgent.get("targetDate").asText()).isEqualTo(soon.toString());
        assertThat(call(actors.get_(chair, "/api/files/{id}", urgent.get("id").asText())).get("urgent").asBoolean()).isTrue();
        boolean listed = false;
        for (JsonNode row : call(actors.get_(chair, "/api/files?committeeId={c}", committee))) {
            if (row.get("id").asText().equals(urgent.get("id").asText())) {
                listed = row.get("urgent").asBoolean();
            }
        }
        assertThat(listed).isTrue();
    }
}
