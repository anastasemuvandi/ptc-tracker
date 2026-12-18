package rw.gov.ptc.decision;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import rw.gov.ptc.common.Ids;
import rw.gov.ptc.decision.service.DecisionService;
import rw.gov.ptc.support.Fixtures;
import rw.gov.ptc.support.IntegrationTest;
import rw.gov.ptc.support.Owner;
import rw.gov.ptc.tenancy.TenantContext;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** A vote whose period has ended is closed by the job; members who did not vote are not counted in favour. */
class VotingPeriodTest extends IntegrationTest {

    @Autowired
    DecisionService decisions;

    @Test
    void voteClosesAtTheEndOfItsPeriod() {
        Fixtures.Tenant t = Fixtures.tenant("VP" + System.nanoTime() % 1_000_000);
        JdbcTemplate owner = Owner.jdbc();
        owner.update("UPDATE committee_session SET status = 'IN_PROGRESS', opened_at = now() WHERE id = ?", t.sessionId());
        UUID item = Ids.newId();
        owner.update("INSERT INTO agenda_item (id, institution_id, session_id, file_id, item_type, position) VALUES (?, ?, ?, ?, 'C', 1)",
                item, t.institutionId(), t.sessionId(), t.fileId());
        UUID ended = Ids.newId();
        UUID running = Ids.newId();
        UUID item2 = Ids.newId();
        owner.update("INSERT INTO agenda_item (id, institution_id, session_id, file_id, item_type, position) VALUES (?, ?, ?, ?, 'C', 2)",
                item2, t.institutionId(), t.sessionId(), t.fileId());
        for (Object[] row : new Object[][]{{ended, item, "now() - interval '1 minute'"}, {running, item2, "now() + interval '10 minutes'"}}) {
            owner.update("""
                    INSERT INTO decision (id, institution_id, session_id, agenda_item_id, file_id, item_type, recommendation_code,
                                          recommendation_text, status, config_snapshot, present_count, eligible_voters,
                                          required_votes, voting_opened_at, voting_closes_at)
                    VALUES (?, ?, ?, ?, ?, 'C', 'APPROVE', 'Approve the addendum', 'VOTING', '{}', 5, 5, 3,
                            now() - interval '20 minutes', %s)
                    """.formatted(row[2]), row[0], t.institutionId(), t.sessionId(), row[1], t.fileId());
        }
        // Two members voted for before the end: 2 of the required 3, so not adopted. All five voted on the other.
        for (int i = 0; i < 5; i++) {
            UUID user = Ids.newId();
            owner.update("INSERT INTO app_user (id, institution_id, email, full_name, status) VALUES (?, ?, ?, 'Voter', 'ACTIVE')",
                    user, t.institutionId(), "voter-" + user + "@example.rw");
            UUID membership = Ids.newId();
            owner.update("""
                    INSERT INTO committee_membership (id, institution_id, committee_id, user_id, role, term_start, term_end)
                    VALUES (?, ?, ?, ?, 'MEMBER', current_date - 10, current_date + 700)
                    """, membership, t.institutionId(), t.committeeId(), user);
            if (i < 2) {
                owner.update("INSERT INTO vote (id, institution_id, decision_id, membership_id, user_id, choice, step_up_verified_at) VALUES (?, ?, ?, ?, ?, 'FOR', now())",
                        Ids.newId(), t.institutionId(), ended, membership, user);
            }
            owner.update("INSERT INTO vote (id, institution_id, decision_id, membership_id, user_id, choice, step_up_verified_at) VALUES (?, ?, ?, ?, ?, 'FOR', now())",
                    Ids.newId(), t.institutionId(), running, membership, user);
        }

        for (Object[] act : new Object[][]{{item, "AMENDMENT_REVIEW", 1}, {item, "RECOMMENDATION", 2},
                {item2, "AMENDMENT_REVIEW", 1}, {item2, "RECOMMENDATION", 2}}) {
            owner.update("""
                    INSERT INTO agenda_activity (id, institution_id, session_id, agenda_item_id, file_id, activity_code, position)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    """, Ids.newId(), t.institutionId(), t.sessionId(), act[0], t.fileId(), act[1], act[2]);
        }
        int closed = TenantContext.callAs(new TenantContext.Scope(t.institutionId(), null, false),
                () -> decisions.closeDue(Instant.now()));
        assertThat(closed).isEqualTo(1);
        Map<String, Object> after = owner.queryForMap("SELECT status, votes_for, voting_closed_at FROM decision WHERE id = ?", ended);
        assertThat(after.get("status")).isEqualTo("NOT_ADOPTED");
        assertThat(after.get("votes_for")).isEqualTo(2);
        assertThat(after.get("voting_closed_at")).isNotNull();
        assertThat(owner.queryForObject("SELECT status FROM decision WHERE id = ?", String.class, running)).isEqualTo("VOTING");
        assertThat(owner.queryForObject("SELECT status FROM agenda_item WHERE id = ?", String.class, item)).isEqualTo("DISCUSSED");

        // A vote still within its period in which everyone eligible has voted is closed too; adopted, it completes
        // the file's review activity along with the recommendation.
        owner.update("UPDATE decision SET votes_for = 5 WHERE id = ?", running);
        assertThat(TenantContext.callAs(new TenantContext.Scope(t.institutionId(), null, false),
                () -> decisions.closeDue(Instant.now()))).isEqualTo(1);
        assertThat(owner.queryForObject("SELECT voting_closed_at IS NOT NULL FROM decision WHERE id = ?", Boolean.class, running)).isTrue();
        assertThat(owner.queryForList("SELECT status FROM agenda_activity WHERE agenda_item_id = ?", String.class, item2))
                .containsOnly("COMPLETED");
        // Not adopted: the recommendation is recorded as not completed with the vote as reason; the review stays.
        assertThat(owner.queryForObject("SELECT status FROM agenda_activity WHERE agenda_item_id = ? AND activity_code = 'AMENDMENT_REVIEW'",
                String.class, item)).isEqualTo("PLANNED");
        Map<String, Object> rec = owner.queryForMap(
                "SELECT status, note FROM agenda_activity WHERE agenda_item_id = ? AND activity_code = 'RECOMMENDATION'", item);
        assertThat(rec.get("status")).isEqualTo("NOT_COMPLETED");
        assertThat((String) rec.get("note")).contains("2 for").contains("3 required of 5 eligible");
    }
}
