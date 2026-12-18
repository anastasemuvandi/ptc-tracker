package rw.gov.ptc.session;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import rw.gov.ptc.common.Ids;
import rw.gov.ptc.evaluation.TestScopes;
import rw.gov.ptc.session.service.SessionService;
import rw.gov.ptc.support.Fixtures;
import rw.gov.ptc.support.IntegrationTest;
import rw.gov.ptc.support.Owner;
import rw.gov.ptc.tenancy.TenantContext;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** When a session opens, the committee's earlier session still in progress ends; untouched items move to the new one. */
class SessionEndedByNextTest extends IntegrationTest {

    @Autowired
    SessionService sessions;

    @Test
    void openingTheNextSessionEndsThePreviousOne() {
        Fixtures.Tenant t = Fixtures.tenant("NX" + System.nanoTime() % 1_000_000);
        JdbcTemplate owner = Owner.jdbc();
        UUID prev = Ids.newId();
        owner.update("""
                INSERT INTO committee_session (id, institution_id, committee_id, session_number, kind, scheduled_at,
                                               committee_size, config_snapshot, status, opened_at)
                VALUES (?, ?, ?, 'S-PREV', 'ORDINARY', now() - interval '1 day', 5, '{}', 'IN_PROGRESS', now() - interval '1 day')
                """, prev, t.institutionId(), t.committeeId());
        // Worked on: one activity recorded, one left. Untouched: nothing recorded.
        UUID worked = Ids.newId();
        UUID untouched = Ids.newId();
        UUID otherFile = TestScopes.file(t, "B", null, null);
        owner.update("INSERT INTO agenda_item (id, institution_id, session_id, file_id, item_type, position) VALUES (?, ?, ?, ?, 'C', 1)",
                worked, t.institutionId(), prev, t.fileId());
        owner.update("INSERT INTO agenda_item (id, institution_id, session_id, file_id, item_type, position) VALUES (?, ?, ?, ?, 'B', 2)",
                untouched, t.institutionId(), prev, otherFile);
        owner.update("""
                INSERT INTO agenda_activity (id, institution_id, session_id, agenda_item_id, file_id, activity_code, position, status, recorded_at)
                VALUES (?, ?, ?, ?, ?, 'AMENDMENT_REVIEW', 1, 'COMPLETED', now())
                """, Ids.newId(), t.institutionId(), prev, worked, t.fileId());
        UUID left = Ids.newId();
        owner.update("""
                INSERT INTO agenda_activity (id, institution_id, session_id, agenda_item_id, file_id, activity_code, position)
                VALUES (?, ?, ?, ?, ?, 'RECOMMENDATION', 2)
                """, left, t.institutionId(), prev, worked, t.fileId());
        owner.update("""
                INSERT INTO agenda_activity (id, institution_id, session_id, agenda_item_id, file_id, activity_code, position)
                VALUES (?, ?, ?, ?, ?, 'DOCUMENT_REVIEW', 1)
                """, Ids.newId(), t.institutionId(), prev, untouched, otherFile);

        // The next session's start comes: it opens, and the previous one ends.
        owner.update("UPDATE committee_session SET scheduled_at = now() - interval '1 minute' WHERE id = ?", t.sessionId());
        TenantContext.callAs(new TenantContext.Scope(t.institutionId(), null, false), () -> sessions.openDue(Instant.now()));

        assertThat(owner.queryForObject("SELECT status FROM committee_session WHERE id = ?", String.class, t.sessionId()))
                .isEqualTo("IN_PROGRESS");
        assertThat(owner.queryForObject("SELECT status FROM committee_session WHERE id = ?", String.class, prev)).isEqualTo("HELD");
        assertThat(owner.queryForObject("SELECT session_id FROM agenda_item WHERE id = ?", UUID.class, untouched))
                .isEqualTo(t.sessionId());
        assertThat(owner.queryForObject("SELECT session_id FROM agenda_activity WHERE agenda_item_id = ?", UUID.class, untouched))
                .isEqualTo(t.sessionId());
        assertThat(owner.queryForObject("SELECT session_id FROM agenda_item WHERE id = ?", UUID.class, worked)).isEqualTo(prev);
        assertThat(owner.queryForObject("SELECT status FROM agenda_activity WHERE id = ?", String.class, left))
                .isEqualTo("NOT_COMPLETED");
    }
}
