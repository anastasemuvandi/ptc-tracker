package rw.gov.ptc.session;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import rw.gov.ptc.common.Ids;
import rw.gov.ptc.session.service.SessionService;
import rw.gov.ptc.support.IntegrationTest;
import rw.gov.ptc.support.Owner;
import rw.gov.ptc.tenancy.TenantContext;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** Once a planned session's start has come, members without a mark are presumed present, before anyone opens it. */
class PresumedAttendanceTest extends IntegrationTest {

    @Autowired
    SessionService sessions;

    private final JdbcTemplate db = Owner.jdbc();
    private final String abbr = "PA" + (System.nanoTime() % 1_000_000);
    private final UUID institution = Ids.newId();
    private final UUID committee = Ids.newId();

    @Test
    void membersArePresumedPresentAtTheScheduledStart() {
        db.update("INSERT INTO institution (id, name, abbreviation, institution_type) VALUES (?, ?, ?, 'AGENCY')",
                institution, "Presumption Agency " + abbr, abbr);
        db.update("INSERT INTO committee_name (id, institution_id, name, code) VALUES (?, ?, 'Committee', ?)", committee, institution, abbr);
        db.update("INSERT INTO committee (id, institution_id, name_id, name, code, size) VALUES (?, ?, ?, 'Committee', ?, 3)",
                committee, institution, committee, abbr);
        UUID chair = user("Chair");
        UUID onLeave = user("On Leave");
        UUID member = user("Member");
        Map<UUID, UUID> seat = Map.of(chair, seat(chair, "CHAIRPERSON"), onLeave, seat(onLeave, "SECRETARY"), member, seat(member, "MEMBER"));

        UUID started = session("now() - interval '5 minutes'");
        UUID later = session("now() + interval '1 day'");
        // An apology recorded before the start keeps its absence mark.
        db.update("""
                INSERT INTO attendance (id, institution_id, session_id, membership_id, user_id, status, recorded_by)
                VALUES (?, ?, ?, ?, ?, 'ABSENT_WITH_PERMISSION', ?)
                """, Ids.newId(), institution, started, seat.get(onLeave), onLeave, chair);

        assertThat(presume()).isEqualTo(1);

        assertThat(status(started, chair)).isEqualTo("PRESENT");
        assertThat(status(started, member)).isEqualTo("PRESENT");
        assertThat(status(started, onLeave)).isEqualTo("ABSENT_WITH_PERMISSION");
        assertThat(db.queryForObject("SELECT recorded_by FROM attendance WHERE session_id = ? AND user_id = ?",
                UUID.class, started, member)).isNull();
        assertThat(db.queryForObject("SELECT status FROM committee_session WHERE id = ?", String.class, started))
                .as("the session opens by itself at its start").isEqualTo("IN_PROGRESS");
        assertThat(db.queryForObject("SELECT opened_at IS NOT NULL AND attendance_presumed_at IS NOT NULL FROM committee_session WHERE id = ?",
                Boolean.class, started)).isTrue();
        assertThat(db.queryForObject("SELECT status FROM committee_session WHERE id = ?", String.class, later))
                .isEqualTo("PLANNED");
        assertThat(db.queryForObject("SELECT count(*) FROM attendance WHERE session_id = ?", Integer.class, later))
                .as("a session whose start has not come is left alone").isZero();

        // Done once: an absence an officer records afterwards is not overwritten on the next run.
        db.update("UPDATE attendance SET status = 'ABSENT_UNJUSTIFIED' WHERE session_id = ? AND user_id = ?", started, member);
        assertThat(presume()).isZero();
        assertThat(status(started, member)).isEqualTo("ABSENT_UNJUSTIFIED");
    }

    private int presume() {
        AtomicInteger n = new AtomicInteger();
        TenantContext.runAs(new TenantContext.Scope(institution, null, false),
                () -> n.set(sessions.openDue(Instant.now())));
        return n.get();
    }

    private String status(UUID session, UUID user) {
        return db.queryForObject("SELECT status FROM attendance WHERE session_id = ? AND user_id = ?", String.class, session, user);
    }

    private UUID user(String name) {
        UUID id = Ids.newId();
        db.update("INSERT INTO app_user (id, institution_id, email, full_name, status) VALUES (?, ?, ?, ?, 'ACTIVE')",
                id, institution, name.toLowerCase().replace(' ', '.') + "." + abbr.toLowerCase() + "@example.rw", name);
        return id;
    }

    private UUID seat(UUID user, String role) {
        UUID id = Ids.newId();
        db.update("""
                INSERT INTO committee_membership (id, institution_id, committee_id, user_id, role, term_start, term_end)
                VALUES (?, ?, ?, ?, ?, current_date - 100, current_date + 30)
                """, id, institution, committee, user, role);
        return id;
    }

    private UUID session(String scheduledAt) {
        UUID id = Ids.newId();
        db.update("""
                INSERT INTO committee_session (id, institution_id, committee_id, session_number, kind, scheduled_at,
                                               status, committee_size, config_snapshot)
                VALUES (?, ?, ?, ?, 'ORDINARY', %s, 'PLANNED', 3, '{}')
                """.formatted(scheduledAt), id, institution, committee, abbr + " " + id.toString().substring(28));
        return id;
    }
}
