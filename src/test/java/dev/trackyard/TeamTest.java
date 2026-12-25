package dev.trackyard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.trackyard.account.Accounts;
import dev.trackyard.account.AttemptLimiter;
import dev.trackyard.account.Caller;
import dev.trackyard.account.Teams;
import dev.trackyard.demo.DemoTeams;
import dev.trackyard.demo.Examples;
import dev.trackyard.job.Job;
import dev.trackyard.job.JobNews;
import dev.trackyard.job.JobRepository;
import dev.trackyard.job.JobStatus;
import dev.trackyard.job.NewJob;
import dev.trackyard.workflow.Step;
import dev.trackyard.workflow.Workflow;
import dev.trackyard.workflow.WorkflowRepository;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Accounts work, and one team can never reach another team's data. */
class TeamTest {

    private static final String PASSWORD = "correct horse battery";

    private static JdbcTemplate jdbc;
    private static JobRepository jobs;
    private static WorkflowRepository workflows;
    private static Accounts accounts;
    private static Teams teams;
    private static DemoTeams demos;

    @BeforeAll
    static void startDatabase() {
        DataSource dataSource = TestDatabase.create();
        jdbc = new JdbcTemplate(dataSource);
        TransactionTemplate transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        JobNews news = new JobNews(jdbc);
        jobs = new JobRepository(jdbc, transaction, news);
        workflows = new WorkflowRepository(jdbc, transaction, jobs, news, new JsonMapper());
        accounts = new Accounts(jdbc, transaction, new BCryptPasswordEncoder());
        teams = new Teams(jdbc);
        demos = new DemoTeams(accounts, new Examples(workflows, new JsonMapper()), workflows, jdbc, transaction);
    }

    @BeforeEach
    void empty() {
        for (String table : List.of("jobs", "workflow_runs", "workflows", "api_keys", "invites", "users")) {
            jdbc.update("DELETE FROM " + table);
        }
    }

    // --- Separation

    @Test
    void teamsCannotSeeOrChangeEachOthersJobs() {
        UUID ann = signUp("ann@example.com").teamId();
        UUID bob = signUp("bob@example.com").teamId();
        UUID id = jobs.add(ann, new NewJob("x", "{}", 0, 1, null, "same-key")).job().id();
        Job run = jobs.claim("w", 1).getFirst();
        jobs.bury(run, "broken");

        assertTrue(jobs.find(bob, id).isEmpty());
        assertTrue(jobs.list(bob, null, null, 50).isEmpty());
        assertEquals(0, jobs.countByStatus(bob).get(JobStatus.DEAD));
        assertTrue(jobs.revive(bob, id).isEmpty());
        assertTrue(jobs.cancel(bob, id).isEmpty());
        // The same idempotency key in another team is a different job
        JobRepository.AddResult other = jobs.add(bob, new NewJob("x", "{}", 0, 1, null, "same-key"));
        assertTrue(other.created());

        assertEquals(JobStatus.DEAD, jobs.find(ann, id).orElseThrow().status());
        assertEquals(1, jobs.list(ann, null, null, 50).size());
        assertTrue(jobs.revive(ann, id).isPresent());
    }

    @Test
    void teamsCannotSeeOrChangeEachOthersWorkflows() {
        UUID ann = signUp("ann@example.com").teamId();
        UUID bob = signUp("bob@example.com").teamId();
        List<Step> steps = List.of(new Step("a", "x", null, null, null, null));
        Workflow workflow = workflows.create(ann, "report", steps, null).orElseThrow();
        UUID run = workflows.start(ann, workflow);

        assertTrue(workflows.find(bob, workflow.id()).isEmpty());
        assertTrue(workflows.list(bob).isEmpty());
        assertTrue(workflows.update(bob, workflow.id(), "stolen", steps, null).isEmpty());
        assertTrue(workflows.findRun(bob, run).isEmpty());
        assertTrue(workflows.listRuns(bob, workflow.id()).isEmpty());
        assertTrue(workflows.listLatestRuns(bob, 20).isEmpty());
        assertFalse(workflows.cancelRun(bob, run));
        assertFalse(workflows.delete(bob, workflow.id()));
        assertTrue(workflows.create(bob, "report", steps, null).isPresent()); // names are per team

        assertEquals("report", workflows.find(ann, workflow.id()).orElseThrow().name());
        assertEquals(1, workflows.findRun(ann, run).orElseThrow().steps().size());
        assertEquals(1, jobs.list(ann, null, null, 50).size());
    }

    @Test
    void teamsCannotTouchEachOthersKeysAndMembers() {
        Caller ann = signUp("ann@example.com");
        Caller bob = signUp("bob@example.com");
        UUID key = teams.createApiKey(ann.teamId(), "app").key().id();
        assertFalse(teams.deleteApiKey(bob.teamId(), key));
        Caller member = join(ann, "amy@example.com");
        assertFalse(teams.removeMember(bob.teamId(), member.userId()));
        assertFalse(teams.removeMember(ann.teamId(), ann.userId())); // owners stay
        assertTrue(teams.removeMember(ann.teamId(), member.userId()));
        assertEquals(1, teams.members(ann.teamId()).size());
    }

    // --- Accounts

    @Test
    void firstPersonTakesOverTheFirstTeamAndOthersGetTheirOwn() {
        UUID first = signUp("ann@example.com").teamId();
        UUID second = signUp("bob@example.com").teamId();
        assertEquals(UUID.fromString("00000000-0000-0000-0000-000000000001"), first);
        assertFalse(first.equals(second));
        assertEquals("ann@example.com's team", jdbc.queryForObject(
                "SELECT name FROM teams WHERE id = ?", String.class, first));
    }

    @Test
    void loginNeedsTheRightPasswordAndSessionsEnd() {
        Caller ann = signUp("Ann@Example.com ");
        assertEquals(ann.userId(), accounts.checkPassword("ANN@example.com", PASSWORD).orElseThrow());
        assertTrue(accounts.checkPassword("ann@example.com", PASSWORD + " ").isEmpty());
        assertTrue(accounts.checkPassword("nobody@example.com", PASSWORD).isEmpty());
        assertTrue(accounts.checkPassword(null, null).isEmpty());

        String session = accounts.startSession(ann.userId());
        assertEquals(ann, accounts.findBySession(session).orElseThrow());
        accounts.endSession(session);
        assertTrue(accounts.findBySession(session).isEmpty());

        String old = accounts.startSession(ann.userId());
        jdbc.update("UPDATE sessions SET expires_at = now() - interval '1 second'");
        assertTrue(accounts.findBySession(old).isEmpty());
    }

    @Test
    void secretsAreNotStoredAsPlainText() {
        Caller ann = signUp("ann@example.com");
        String session = accounts.startSession(ann.userId());
        String key = teams.createApiKey(ann.teamId(), "app").secret();
        String invite = teams.invite(ann.teamId());
        String everything = jdbc.queryForObject("""
                SELECT concat((SELECT string_agg(u::text, '') FROM users u), (SELECT string_agg(s::text, '') FROM sessions s),
                    (SELECT string_agg(k::text, '') FROM api_keys k), (SELECT string_agg(i::text, '') FROM invites i))
                """, String.class);
        for (String secret : List.of(PASSWORD, session, key, invite)) {
            assertFalse(everything.contains(secret));
        }
    }

    @Test
    void apiKeyBelongsToItsTeamAndStopsWhenDeleted() {
        Caller ann = signUp("ann@example.com");
        Teams.NewApiKey created = teams.createApiKey(ann.teamId(), "app");
        assertEquals(new Caller(ann.teamId(), null, false, false), accounts.findByApiKey(created.secret()).orElseThrow());
        assertTrue(teams.apiKeys(ann.teamId()).getFirst().lastUsedAt() != null);
        assertTrue(teams.deleteApiKey(ann.teamId(), created.key().id()));
        assertTrue(accounts.findByApiKey(created.secret()).isEmpty());
    }

    @Test
    void inviteWorksOnceAndOnlyBeforeItExpires() {
        Caller ann = signUp("ann@example.com");
        String invite = teams.invite(ann.teamId());
        // A failed sign-up must not use up the invite
        assertThrows(DuplicateKeyException.class, () -> accounts.signUp("ann@example.com", PASSWORD, null, invite));
        assertTrue(teams.invitedTo(invite).isPresent());

        UUID amy = accounts.signUp("amy@example.com", PASSWORD, null, invite);
        Caller member = accounts.findBySession(accounts.startSession(amy)).orElseThrow();
        assertEquals(ann.teamId(), member.teamId());
        assertFalse(member.owner());
        assertThrows(IllegalArgumentException.class,
                () -> accounts.signUp("eve@example.com", PASSWORD, null, invite));

        String expired = teams.invite(ann.teamId());
        jdbc.update("UPDATE invites SET expires_at = now() - interval '1 second'");
        assertThrows(IllegalArgumentException.class,
                () -> accounts.signUp("eve@example.com", PASSWORD, null, expired));
    }

    @Test
    void badSignUpsAreRefused() {
        signUp("ann@example.com");
        assertThrows(DuplicateKeyException.class, () -> signUp("ANN@example.com"));
        for (String email : new String[] {null, "", "ann", "ann@home", "a b@example.com"}) {
            assertThrows(IllegalArgumentException.class, () -> accounts.signUp(email, PASSWORD, "Team", null));
        }
        for (String password : new String[] {null, "short", "x".repeat(73), "é".repeat(40)}) {
            assertThrows(IllegalArgumentException.class,
                    () -> accounts.signUp("new@example.com", password, "Team", null));
        }
        assertThrows(IllegalArgumentException.class, () -> accounts.signUp("new@example.com", PASSWORD, " ", null));
    }

    @Test
    void tooManyWrongPasswordsAreBlocked() {
        AttemptLimiter limiter = new AttemptLimiter(10, Duration.ofMinutes(15));
        for (int i = 0; i < 10; i++) {
            assertFalse(limiter.isBlocked("ann 1.2.3.4"));
            limiter.count("ann 1.2.3.4");
        }
        assertTrue(limiter.isBlocked("ann 1.2.3.4"));
        assertFalse(limiter.isBlocked("ann 5.6.7.8"));
    }

    @Test
    void changingAPasswordLogsOutEveryOtherBrowser() {
        UUID user = signUp("ann@example.com").userId();
        String here = accounts.startSession(user);
        String elsewhere = accounts.startSession(user);
        assertFalse(accounts.changePassword(user, "wrong password", "a new password", here));
        assertThrows(IllegalArgumentException.class, () -> accounts.changePassword(user, PASSWORD, "short", here));
        assertTrue(accounts.findBySession(elsewhere).isPresent());

        assertTrue(accounts.changePassword(user, PASSWORD, "a new password", here));
        assertTrue(accounts.findBySession(here).isPresent());
        assertTrue(accounts.findBySession(elsewhere).isEmpty());
        assertTrue(accounts.checkPassword("ann@example.com", PASSWORD).isEmpty());
        assertEquals(user, accounts.checkPassword("ann@example.com", "a new password").orElseThrow());
    }

    @Test
    void resetLinkWorksOnceAndLogsOutEverywhere() {
        UUID user = signUp("ann@example.com").userId();
        String session = accounts.startSession(user);
        assertTrue(accounts.startReset("nobody@example.com").isEmpty());
        String link = accounts.startReset(" Ann@Example.com ").orElseThrow();
        String other = accounts.startReset("ann@example.com").orElseThrow();

        assertThrows(IllegalArgumentException.class, () -> accounts.finishReset(link, "short"));
        accounts.finishReset(link, "a new password");
        assertEquals(user, accounts.checkPassword("ann@example.com", "a new password").orElseThrow());
        assertTrue(accounts.findBySession(session).isEmpty());
        for (String used : List.of(link, other, "made up")) {
            assertThrows(IllegalArgumentException.class, () -> accounts.finishReset(used, "another password"));
        }
        String late = accounts.startReset("ann@example.com").orElseThrow();
        jdbc.update("UPDATE password_resets SET expires_at = now() - interval '1 second'");
        assertThrows(IllegalArgumentException.class, () -> accounts.finishReset(late, "another password"));
    }

    // --- Demo

    @Test
    void everyVisitorGetsTheirOwnDemoWithExamples() {
        Caller first = login(demos.create().userId());
        DemoTeams.Demo second = demos.create();
        assertTrue(first.demo());
        assertEquals(2, workflows.list(first.teamId()).size());
        assertEquals(5, jobs.list(first.teamId(), null, null, 50).size());
        assertTrue(workflows.findRun(first.teamId(), second.runId()).isEmpty());
        // Visitors must not get what belongs to the owner of the server
        assertEquals(UUID.fromString("00000000-0000-0000-0000-000000000001"), signUp("ann@example.com").teamId());
    }

    @Test
    void onlyOldDemosAreDeleted() {
        Caller old = login(demos.create().userId());
        Caller recent = login(demos.create().userId());
        Caller ann = signUp("ann@example.com");
        teams.createApiKey(old.teamId(), "key");
        jdbc.update("UPDATE teams SET created_at = now() - interval '2 days' WHERE id IN (?, ?)",
                old.teamId(), ann.teamId());
        demos.deleteOld();
        assertTrue(teams.members(old.teamId()).isEmpty());
        assertTrue(jobs.list(old.teamId(), null, null, 50).isEmpty());
        assertEquals(1, teams.members(recent.teamId()).size());
        assertEquals(5, jobs.list(recent.teamId(), null, null, 50).size());
        assertEquals(1, teams.members(ann.teamId()).size()); // a normal team stays, however old
    }

    // --- Helpers

    private static Caller signUp(String email) {
        return login(accounts.signUp(email, PASSWORD, email.strip() + "'s team", null));
    }

    private static Caller join(Caller owner, String email) {
        return login(accounts.signUp(email, PASSWORD, null, teams.invite(owner.teamId())));
    }

    private static Caller login(UUID userId) {
        return accounts.findBySession(accounts.startSession(userId)).orElseThrow();
    }
}
