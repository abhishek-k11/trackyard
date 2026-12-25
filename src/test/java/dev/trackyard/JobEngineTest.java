package dev.trackyard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import dev.trackyard.job.ActivityRepository;
import dev.trackyard.job.Cleanup;
import dev.trackyard.job.CleanupProperties;
import dev.trackyard.job.Job;
import dev.trackyard.job.JobLog;
import dev.trackyard.job.JobLogs;
import dev.trackyard.job.JobNews;
import dev.trackyard.job.JobRepository;
import dev.trackyard.job.JobStatus;
import dev.trackyard.job.NewJob;
import dev.trackyard.worker.JobHandler;
import dev.trackyard.worker.JobHandlers;
import dev.trackyard.worker.JobMetrics;
import dev.trackyard.worker.PermanentJobException;
import dev.trackyard.worker.Worker;
import dev.trackyard.worker.WorkerProperties;
import dev.trackyard.workflow.Schedule;
import dev.trackyard.workflow.Step;
import dev.trackyard.workflow.StepInputs;
import dev.trackyard.workflow.StepRules;
import dev.trackyard.workflow.WorkflowRepository;
import dev.trackyard.workflow.WorkflowRun;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Tests the queue and worker against a real PostgreSQL, because the locking is what matters. */
class JobEngineTest {

    /** Created by the database migrations. */
    private static final UUID TEAM = UUID.fromString("00000000-0000-0000-0000-000000000001");

    private static DataSource dataSource;
    private static JdbcTemplate jdbc;
    private static TransactionTemplate transaction;
    private static JobRepository jobs;
    private static WorkflowRepository workflows;
    private static JobLogs logs;

    private final List<Worker> workers = new ArrayList<>();
    private final SimpleMeterRegistry metrics = new SimpleMeterRegistry();

    @BeforeAll
    static void startDatabase() {
        dataSource = TestDatabase.create();
        jdbc = new JdbcTemplate(dataSource);
        transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        JobNews news = new JobNews(jdbc);
        jobs = new JobRepository(jdbc, transaction, news);
        workflows = new WorkflowRepository(jdbc, transaction, jobs, news, new JsonMapper());
        logs = new JobLogs(jdbc, news);
    }

    @BeforeEach
    void emptyQueue() {
        jdbc.update("DELETE FROM jobs");
        jdbc.update("DELETE FROM workflow_runs");
        jdbc.update("DELETE FROM workflows");
    }

    @AfterEach
    void stopWorkers() {
        workers.forEach(Worker::stop);
    }

    @Test
    void historyHasTheNewestRunsOfEachWorkflow() {
        Step step = new Step("a", "x", new JsonMapper().readTree("{}"), List.of(), 1, null);
        List<UUID> runs = new ArrayList<>();
        for (String name : List.of("one", "two")) {
            var workflow = workflows.create(TEAM, name, List.of(step), null).orElseThrow();
            for (int i = 0; i < 4; i++) {
                runs.add(workflows.start(TEAM, workflow));
            }
        }
        List<UUID> newest = new ArrayList<>(runs.subList(5, 8));
        newest.addAll(runs.subList(1, 4));
        assertEquals(Set.copyOf(newest), workflows.listLatestRuns(TEAM, 3).stream().map(WorkflowRun::id).collect(Collectors.toSet()));
        assertEquals(runs.getLast(), workflows.listLatestRuns(TEAM, 3).getFirst().id());
        assertEquals(2, workflows.listLatestRuns(TEAM, 1).size());
    }

    // --- Queue

    @Test
    void manyWorkersNeverRunTheSameJobTwice() {
        Map<UUID, AtomicInteger> runs = new ConcurrentHashMap<>();
        JobHandler counter = handler("count",
                job -> runs.computeIfAbsent(job.id(), id -> new AtomicInteger()).incrementAndGet());
        for (int i = 0; i < 500; i++) {
            add("count", 4);
        }
        for (int i = 0; i < 4; i++) {
            startWorker(counter);
        }
        waitFor(() -> jobs.countByStatus(TEAM).get(JobStatus.COMPLETED) == 500);
        assertEquals(500, runs.size());
        assertTrue(runs.values().stream().allMatch(count -> count.get() == 1));
    }

    @Test
    void workerNeverGetsMoreJobsThanItAsksFor() {
        for (int i = 0; i < 50; i++) {
            add("x", 4);
        }
        List<Job> claimed = transaction.execute(status -> {
            // Forces a plan that PostgreSQL sometimes picks by itself. It runs subqueries once per row,
            // and an earlier version of claim then took all 50 jobs.
            for (String choice : List.of("hashagg", "sort", "hashjoin", "mergejoin", "material", "memoize")) {
                jdbc.execute("SET LOCAL enable_" + choice + " = off");
            }
            return jobs.claim("w", 3);
        });
        assertEquals(3, claimed.size());
        assertEquals(3, jobs.countByStatus(TEAM).get(JobStatus.RUNNING));
    }

    @Test
    void logShowsWhatAJobDoesWhileItRuns() {
        CountDownLatch seen = new CountDownLatch(1);
        startWorker(talking("talk", (job, log) -> {
            log.write("Line of attempt " + job.attempts() + "\0");
            if (job.attempts() == 1) {
                throw new IllegalStateException("Oops");
            }
            seen.await();
        }));
        UUID id = add("talk", 3);
        waitFor(() -> lines(id).size() == 3);
        assertEquals(JobStatus.RUNNING, status(id)); // the lines are there before the job is done
        assertEquals("1 Line of attempt 1", lines(id).get(0));
        assertTrue(lines(id).get(1).startsWith("1 Attempt 1 of 3 failed: java.lang.IllegalStateException: Oops"));
        assertEquals("2 Line of attempt 2", lines(id).get(2));
        assertTrue(logs.list(UUID.randomUUID(), id).isEmpty()); // another team
        seen.countDown();
        waitFor(() -> status(id) == JobStatus.COMPLETED);
    }

    @Test
    void endlessLogsAreCutOff() {
        startWorker(talking("talk", (job, log) -> {
            for (int i = 0; i < 2000; i++) {
                log.write("x".repeat(3000));
            }
        }));
        UUID id = add("talk", 1);
        waitFor(() -> status(id) == JobStatus.COMPLETED && lines(id).size() == 501);
        assertTrue(lines(id).getLast().contains("log is full"));
        assertTrue(lines(id).getFirst().length() < 2100);
    }

    @Test
    void failuresAreMeasuredFromZero() {
        startWorker(handler("x", job -> { }));
        // Prometheus can't see the first failure if the counter only appears with it
        assertEquals(0, metrics.find("trackyard.job.run").tag("outcome", "dead").timer().count());
    }

    @Test
    void sameIdempotencyKeyAddsOnlyOneJob() {
        NewJob request = new NewJob("x", "{}", 0, 4, null, "order-42");
        JobRepository.AddResult first = jobs.add(TEAM, request);
        JobRepository.AddResult second = jobs.add(TEAM, request);
        assertTrue(first.created());
        assertFalse(second.created());
        assertEquals(first.job().id(), second.job().id());
    }

    @Test
    void higherPriorityGoesFirstAndFutureJobsWait() {
        jobs.add(TEAM, new NewJob("low", "{}", 0, 4, null, null));
        jobs.add(TEAM, new NewJob("high", "{}", 10, 4, null, null));
        jobs.add(TEAM, new NewJob("later", "{}", 99, 4, Instant.now().plusSeconds(3600), null));
        assertEquals("high", jobs.claim("w", 1).getFirst().type());
        assertEquals("low", jobs.claim("w", 1).getFirst().type());
        assertTrue(jobs.claim("w", 1).isEmpty());
    }

    @Test
    void oldRunCannotTouchAJobThatWasTakenAway() {
        add("x", 4);
        Job oldRun = jobs.claim("w", 1).getFirst();
        goQuiet(oldRun);
        assertEquals(1, jobs.recoverAbandoned(Duration.ofSeconds(20)).size());
        Job newRun = jobs.claim("w", 1).getFirst(); // same worker, new attempt

        assertFalse(jobs.heartbeat(oldRun));
        assertFalse(jobs.complete(oldRun, null));
        assertTrue(jobs.complete(newRun, null));
    }

    @Test
    void jobThatKeepsCrashingItsWorkerEndsUpDead() {
        UUID id = add("x", 2);
        for (int i = 0; i < 2; i++) {
            goQuiet(jobs.claim("w", 1).getFirst());
            jobs.recoverAbandoned(Duration.ofSeconds(20));
        }
        assertEquals(JobStatus.DEAD, status(id));
        assertTrue(job(id).lastError().contains("stopped responding"));
    }

    // --- Worker

    @Test
    void failedJobIsRetriedUntilItWorks() {
        UUID id = add("flaky", 4);
        startWorker(handler("flaky", job -> {
            if (job.attempts() < 3) {
                throw new IllegalStateException("not yet");
            }
        }));
        waitFor(() -> status(id) == JobStatus.COMPLETED);
        assertEquals(3, job(id).attempts());
        waitFor(() -> runs("completed") == 1); // measured right after it is saved
        assertEquals(2, runs("retried"));
    }

    @Test
    void jobOutOfAttemptsIsDeadAndCanBeRevived() {
        UUID id = add("broken", 2);
        AtomicInteger runs = new AtomicInteger();
        startWorker(handler("broken", job -> {
            if (runs.incrementAndGet() <= 2) {
                throw new IllegalStateException("bad \0 error"); // a zero character must not break saving
            }
        }));
        waitFor(() -> status(id) == JobStatus.DEAD);
        assertEquals(2, job(id).attempts());

        assertTrue(jobs.revive(TEAM, id).isPresent());
        waitFor(() -> status(id) == JobStatus.COMPLETED);
    }

    @Test
    void permanentFailureIsNotRetried() {
        UUID id = add("invalid", 4);
        startWorker(handler("invalid", job -> {
            throw new PermanentJobException("bad input");
        }));
        waitFor(() -> status(id) == JobStatus.DEAD);
        assertEquals(1, job(id).attempts());
    }

    @Test
    void sleepingWorkerWakesUpForANewJob() throws InterruptedException {
        startWorker(handler("x", job -> { }), Duration.ofMinutes(1)); // looking by itself would take too long
        Thread.sleep(500); // now it sleeps
        for (int i = 0; i < 5; i++) {
            UUID id = add("x", 4);
            waitFor(() -> status(id) == JobStatus.COMPLETED);
            Duration waited = Duration.between(job(id).createdAt(), job(id).startedAt());
            assertTrue(waited.compareTo(Duration.ofSeconds(2)) < 0, "Waited " + waited);
        }
    }

    @Test
    void slowJobKeepsItsLockWhileHeartbeatsArrive() {
        UUID id = add("slow", 4);
        startWorker(handler("slow", job -> Thread.sleep(2500))); // longer than abandonedAfter
        startWorker(handler("slow", job -> Thread.sleep(2500)));
        waitFor(() -> status(id) == JobStatus.COMPLETED);
        assertEquals(1, job(id).attempts());
    }

    @Test
    void jobThatRunsTooLongIsStopped() {
        UUID id = add("stuck", 1);
        startWorker(handler("stuck", job -> Thread.sleep(60_000)));
        waitFor(() -> status(id) == JobStatus.DEAD);
        assertTrue(job(id).lastError().startsWith("Timed out"));
    }

    @Test
    void stoppingAWorkerHandsItsJobBack() throws InterruptedException {
        UUID id = add("long", 1);
        CountDownLatch started = new CountDownLatch(1);
        Worker worker = startWorker(handler("long", job -> {
            started.countDown();
            Thread.sleep(60_000);
        }));
        assertTrue(started.await(10, TimeUnit.SECONDS));
        worker.stop();
        assertEquals(JobStatus.PENDING, status(id));
        assertEquals(0, job(id).attempts());
    }

    @Test
    void retryDelayTriplesUpToTheLimit() {
        WorkerProperties settings = new WorkerProperties(true, 1, Duration.ZERO, Duration.ZERO, Duration.ZERO,
                Duration.ZERO, Duration.ZERO, Duration.ofSeconds(10), Duration.ofHours(1));
        assertEquals(Duration.ofSeconds(10), settings.retryDelay(1));
        assertEquals(Duration.ofSeconds(30), settings.retryDelay(2));
        assertEquals(Duration.ofSeconds(90), settings.retryDelay(3));
        assertEquals(Duration.ofHours(1), settings.retryDelay(50));
    }

    // --- Workflows

    @Test
    void stepsRunInOrderAndSideBySide() throws InterruptedException {
        List<String> order = new CopyOnWriteArrayList<>();
        CountDownLatch bothMiddleSteps = new CountDownLatch(2);
        UUID run = start(step("a"), step("b", "a"), step("c", "a"), step("d", "b", "c"));
        startWorker(handler("x", job -> {
            if (Set.of("b", "c").contains(job.stepName())) {
                bothMiddleSteps.countDown();
                // Passes only if b and c are running at the same time
                assertTrue(bothMiddleSteps.await(5, TimeUnit.SECONDS));
            }
            order.add(job.stepName());
        }));
        waitForRun(run, WorkflowRun.Status.COMPLETED);
        assertEquals(4, order.size());
        assertEquals("a", order.getFirst());
        assertEquals("d", order.getLast());
    }

    @Test
    void stepAfterTwoParentsAlwaysStartsWhenBothFinishAtOnce() {
        List<UUID> runs = new ArrayList<>();
        workflows.create(TEAM, "race", List.of(step("a"), step("b"), step("c", "a", "b")), null);
        for (int i = 0; i < 100; i++) {
            runs.add(workflows.start(TEAM, workflows.list(TEAM).getFirst()));
        }
        for (int i = 0; i < 3; i++) {
            startWorker(handler("x", job -> { }));
        }
        waitFor(() -> jobs.countByStatus(TEAM).get(JobStatus.COMPLETED) == 300);
        runs.forEach(run -> assertEquals(WorkflowRun.Status.COMPLETED, run(run).status()));
    }

    @Test
    void deadStepCancelsOnlyWhatComesAfterItAndRetryContinues() {
        AtomicBoolean broken = new AtomicBoolean(true);
        // a -> b -> c, and other -> last on its own
        UUID run = start(step("a"), step("b", "a"), step("c", "b"), step("other"), step("last", "other"));
        startWorker(handler("x", job -> {
            if (job.stepName().equals("a") && broken.get()) {
                throw new PermanentJobException("broken");
            }
        }));
        waitForRun(run, WorkflowRun.Status.FAILED);
        assertEquals(Map.of("a", JobStatus.DEAD, "b", JobStatus.CANCELLED, "c", JobStatus.CANCELLED,
                "other", JobStatus.COMPLETED, "last", JobStatus.COMPLETED), stepStatuses(run));

        broken.set(false);
        UUID dead = run(run).steps().stream().filter(s -> s.name().equals("a")).findFirst().orElseThrow().jobId();
        assertTrue(jobs.revive(TEAM, dead).isPresent());
        waitForRun(run, WorkflowRun.Status.COMPLETED);
        assertTrue(stepStatuses(run).values().stream().allMatch(s -> s == JobStatus.COMPLETED));
    }

    @Test
    void retryingOneOfTwoDeadStepsKeepsTheirSharedStepCancelled() {
        UUID run = start(step("a"), step("b"), step("c", "a", "b"));
        for (Job job : jobs.claim("w", 2)) {
            jobs.bury(job, "broken");
        }
        assertEquals(WorkflowRun.Status.FAILED, run(run).status());

        for (String name : List.of("a", "b")) {
            UUID dead = run(run).steps().stream().filter(s -> s.name().equals(name)).findFirst().orElseThrow().jobId();
            jobs.revive(TEAM, dead);
            jobs.complete(jobs.claim("w", 1).getFirst(), null);
            boolean last = name.equals("b");
            assertEquals(last ? JobStatus.PENDING : JobStatus.CANCELLED, stepStatuses(run).get("c"));
            assertEquals(last ? WorkflowRun.Status.RUNNING : WorkflowRun.Status.FAILED, run(run).status());
        }
    }

    @Test
    void crashOnTheLastAttemptFailsTheRun() {
        UUID run = start(new Step("a", "x", null, null, 1, null), step("b", "a"));
        goQuiet(jobs.claim("w", 1).getFirst());
        jobs.recoverAbandoned(Duration.ofSeconds(20));
        assertEquals(WorkflowRun.Status.FAILED, run(run).status());
        assertEquals(JobStatus.CANCELLED, stepStatuses(run).get("b"));
    }

    @Test
    void editingAWorkflowKeepsPositionsAndLeavesOldRunsAlone() {
        UUID run = start(step("a"), step("b", "a"));
        UUID id = run(run).workflowId();
        Step moved = new Step("new", "x", null, null, null, new Step.Position(40, 80));
        workflows.update(TEAM, id, "renamed", List.of(moved), null).orElseThrow();
        assertEquals("renamed", workflows.find(TEAM, id).orElseThrow().name());
        assertEquals(List.of(moved.position()),
                workflows.find(TEAM, id).orElseThrow().steps().stream().map(Step::position).toList());
        assertEquals(Set.of("a", "b"), stepStatuses(run).keySet());
    }

    @Test
    void brokenWorkflowsAreRefused() {
        assertRefused("loop", step("a", "b"), step("b", "a"));
        assertRefused("loop", step("a", "a"));
        assertRefused("doesn't exist", step("a", "missing"));
        assertRefused("Two steps", step("a"), step("a"));
        assertRefused("unknown type", new Step("a", "nope", null, null, null, null));
        assertRefused("1 to 100 steps");
        assertRefused("doesn't come after",
                step("a"), new Step("b", "x", payload("{\"v\": \"{{a.rows}}\"}"), null, null, null));
    }

    @Test
    void activityCountsWhatFinishedInEachPart() {
        for (int i = 0; i < 3; i++) {
            add("x", 1);
        }
        List<Job> claimed = jobs.claim("w", 3);
        jobs.complete(claimed.get(0), null);
        jobs.complete(claimed.get(1), null);
        jobs.bury(claimed.get(2), "broken");
        jdbc.update("""
                UPDATE jobs SET finished_at = now() - interval '4 minutes', started_at = now() - interval '4 minutes 2 seconds'
                WHERE id = ?""", claimed.get(0).id());
        jdbc.update("UPDATE jobs SET finished_at = now() - interval '2 hours' WHERE id = ?", claimed.get(1).id());

        var activity = new ActivityRepository(jdbc).latest(TEAM, Duration.ofMinutes(2), 30);
        assertEquals(30, activity.bars().size());
        assertEquals(1, activity.completed()); // the other one finished too long ago
        assertEquals(1, activity.failed());
        assertEquals(1, activity.bars().get(27).completed());
        assertEquals(1, activity.bars().getLast().failed());
        assertEquals(2000, activity.typicalMillis());
    }

    // --- Results

    @Test
    void laterStepsCanUseResults() {
        Step last = new Step("last", "x", payload("""
                {"rows": "{{Fetch v1.0.rows}}", "text": "{{ Fetch v1.0.names.1 }} of {{Fetch v1.0.rows}}", "plain": 1}"""),
                List.of("middle"), 1, null);
        UUID run = start(step("Fetch v1.0"), step("middle", "Fetch v1.0"), last);
        startWorker(answering("x", job -> switch (job.stepName()) {
            case "Fetch v1.0" -> Map.of("rows", 12, "names", List.of("a", "b \0$1"));
            case "last" -> job.payload();
            default -> null;
        }));
        waitForRun(run, WorkflowRun.Status.COMPLETED);
        assertEquals(new JsonMapper().writeValueAsString("{\"rows\":12,\"text\":\"b $1 of 12\",\"plain\":1}"),
                stepRun(run, "last").result());
    }

    @Test
    void missingResultFailsTheStepAtOnce() {
        UUID run = start(step("a"), new Step("b", "x", payload("{\"v\": \"{{a.nope}}\"}"), List.of("a"), 4, null));
        startWorker(answering("x", job -> Map.of("rows", 1)));
        waitForRun(run, WorkflowRun.Status.FAILED);
        assertEquals(1, stepRun(run, "b").attempts());
        assertTrue(stepRun(run, "b").lastError().contains("has no 'nope'"));
    }

    // --- Cancelling and deleting

    @Test
    void cancellingARunStopsItsSteps() throws InterruptedException {
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch interrupted = new CountDownLatch(1);
        UUID run = start(step("a"), step("b", "a"));
        startWorker(handler("x", job -> {
            started.countDown();
            try {
                Thread.sleep(20_000);
            } catch (InterruptedException e) {
                interrupted.countDown();
                throw e;
            }
        }));
        assertTrue(started.await(5, TimeUnit.SECONDS));
        assertTrue(workflows.cancelRun(TEAM, run));
        assertFalse(workflows.cancelRun(TEAM, run));
        assertTrue(interrupted.await(5, TimeUnit.SECONDS));
        waitFor(() -> runs("lost") == 1);
        assertEquals(Map.of("a", JobStatus.CANCELLED, "b", JobStatus.CANCELLED), stepStatuses(run));
        assertEquals(WorkflowRun.Status.CANCELLED, run(run).status());
    }

    @Test
    void onlyUnfinishedJobsOutsideWorkflowsCanBeCancelled() {
        UUID id = add("x", 4);
        assertEquals(JobStatus.CANCELLED, jobs.cancel(TEAM, id).orElseThrow().status());
        assertTrue(jobs.cancel(TEAM, id).isEmpty());
        assertTrue(jobs.claim("w", 10).isEmpty());
        UUID run = start(step("a"));
        assertTrue(jobs.cancel(TEAM, stepRun(run, "a").jobId()).isEmpty());
    }

    @Test
    void workflowsCanBeDeletedWhileTheyRun() {
        for (int i = 0; i < 40; i++) {
            workflows.create(TEAM, "w" + i, List.of(step("a"), step("b"), step("c", "a", "b")), null);
        }
        for (int i = 0; i < 3; i++) {
            startWorker(handler("x", job -> Thread.sleep(2)));
        }
        workflows.list(TEAM).forEach(workflow -> {
            for (int i = 0; i < 5; i++) {
                workflows.start(TEAM, workflow);
            }
            assertTrue(workflows.delete(TEAM, workflow.id()));
        });
        assertTrue(workflows.list(TEAM).isEmpty());
        assertTrue(jobs.list(TEAM, null, null, 50).isEmpty());
        UUID after = add("x", 1); // the workers are still fine
        waitFor(() -> status(after) == JobStatus.COMPLETED);
    }

    @Test
    void onlyOldFinishedWorkIsCleanedUp() {
        UUID oldJob = add("x", 1);
        jobs.cancel(TEAM, oldJob);
        UUID oldRun = start(step("a"));
        workflows.cancelRun(TEAM, oldRun);
        jdbc.update("UPDATE jobs SET created_at = now() - interval '40 days', finished_at = now() - interval '40 days'");
        jdbc.update("UPDATE workflow_runs SET finished_at = now() - interval '40 days'");
        UUID recent = add("x", 1);
        jobs.cancel(TEAM, recent);
        UUID waiting = add("x", 1);
        jdbc.update("UPDATE jobs SET created_at = now() - interval '40 days' WHERE id = ?", waiting);

        new Cleanup(jdbc, transaction, new CleanupProperties(Duration.ofDays(30))).deleteOld();
        assertTrue(jobs.find(TEAM, oldJob).isEmpty());
        assertTrue(workflows.findRun(TEAM, oldRun).isEmpty());
        assertTrue(jobs.find(TEAM, recent).isPresent());
        assertTrue(jobs.find(TEAM, waiting).isPresent());
    }

    // --- Schedules

    @Test
    void scheduledWorkflowStartsOnceHoweverManyWorkersLook() throws InterruptedException {
        UUID id = workflows.create(TEAM, "nightly", List.of(step("a")), new Schedule("0 3 * * *", "Asia/Kolkata"))
                .orElseThrow().id();
        assertFalse(workflows.startNextDue());
        makeDue(id);
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            threads.add(Thread.ofVirtual().start(() -> workflows.startNextDue()));
        }
        for (Thread thread : threads) {
            thread.join();
        }
        assertEquals(1, workflows.listRuns(TEAM, id).size());
        assertTrue(workflows.listRuns(TEAM, id).getFirst().scheduled());
        Instant next = workflows.find(TEAM, id).orElseThrow().nextRunAt();
        assertEquals("03:00", next.atZone(ZoneId.of("Asia/Kolkata")).toLocalTime().toString());
        assertTrue(next.isAfter(Instant.now()));

        makeDue(id);
        assertTrue(workflows.startNextDue());
        assertEquals(1, workflows.listRuns(TEAM, id).size()); // skipped, the first one is still going
        jobs.complete(jobs.claim("w", 1).getFirst(), null);
        makeDue(id);
        assertTrue(workflows.startNextDue());
        assertEquals(2, workflows.listRuns(TEAM, id).size());
    }

    @Test
    void brokenSchedulesAreRefused() {
        Schedule.check(new Schedule(" */15 9-17 * * MON-FRI ", "Europe/Amsterdam"));
        for (Schedule wrong : List.of(new Schedule("0 9 * *", "UTC"), new Schedule("0 0 9 * * *", "UTC"),
                new Schedule("99 9 * * *", "UTC"), new Schedule("0 9 * * *", "Mars/Base"),
                new Schedule("0 0 31 2 *", "UTC"), new Schedule(null, "UTC"), new Schedule("0 9 * * *", null))) {
            assertThrows(IllegalArgumentException.class, () -> Schedule.check(wrong), wrong.toString());
        }
    }

    // --- Helpers

    private static void makeDue(UUID workflowId) {
        jdbc.update("UPDATE workflows SET next_run_at = now() - interval '3 days' WHERE id = ?", workflowId);
    }

    private static JsonNode payload(String text) {
        return new JsonMapper().readTree(text);
    }

    private static WorkflowRun.StepRun stepRun(UUID run, String name) {
        return run(run).steps().stream().filter(step -> step.name().equals(name)).findFirst().orElseThrow();
    }

    private static Step step(String name, String... dependsOn) {
        return new Step(name, "x", null, List.of(dependsOn), null, null);
    }

    private static UUID start(Step... steps) {
        return workflows.start(TEAM, workflows.create(TEAM, "test", List.of(steps), null).orElseThrow());
    }

    private static WorkflowRun run(UUID id) {
        return workflows.findRun(TEAM, id).orElseThrow();
    }

    private static Map<String, JobStatus> stepStatuses(UUID runId) {
        return run(runId).steps().stream()
                .collect(Collectors.toMap(WorkflowRun.StepRun::name, WorkflowRun.StepRun::status));
    }

    private static void waitForRun(UUID id, WorkflowRun.Status status) {
        waitFor(() -> run(id).status() == status);
    }

    private static void assertRefused(String message, Step... steps) {
        String actual = assertThrows(IllegalArgumentException.class,
                () -> StepRules.check(List.of(steps), Set.of("x"))).getMessage();
        assertTrue(actual.contains(message), actual);
    }

    private interface Talker {
        void run(Job job, JobLog log) throws Exception;
    }

    private interface Work {
        void run(Job job) throws Exception;
    }

    private interface Answer {
        Object run(Job job) throws Exception;
    }

    private static List<String> lines(UUID id) {
        return logs.list(TEAM, id).stream().map(line -> line.attempt() + " " + line.text()).toList();
    }

    private static JobHandler handler(String type, Work work) {
        return answering(type, job -> {
            work.run(job);
            return null;
        });
    }

    private static JobHandler answering(String type, Answer work) {
        return new JobHandler() {
            @Override
            public String type() {
                return type;
            }

            @Override
            public Object run(Job job, JobLog log) throws Exception {
                return work.run(job);
            }
        };
    }

    private static JobHandler talking(String type, Talker work) {
        return new JobHandler() {
            @Override
            public String type() {
                return type;
            }

            @Override
            public Object run(Job job, JobLog log) throws Exception {
                work.run(job, log);
                return null;
            }
        };
    }

    private Worker startWorker(JobHandler handler) {
        return startWorker(handler, Duration.ofMillis(50));
    }

    private Worker startWorker(JobHandler handler, Duration pollInterval) {
        WorkerProperties fast = new WorkerProperties(true, 10, pollInterval,
                Duration.ofMillis(200), Duration.ofMillis(1500),
                Duration.ofSeconds(4), Duration.ofMillis(300),
                Duration.ofMillis(50), Duration.ofSeconds(1));
        Worker worker = new Worker(jobs, new JobHandlers(List.of(handler)),
                new StepInputs(jdbc, new JsonMapper()), new JsonMapper(), fast, dataSource, new JobMetrics(metrics), logs);
        workers.add(worker);
        worker.start();
        return worker;
    }

    /** How many runs with this outcome were measured. */
    private long runs(String outcome) {
        Timer timer = metrics.find("trackyard.job.run").tag("outcome", outcome).timer();
        return timer == null ? 0 : timer.count();
    }

    private static UUID add(String type, int maxAttempts) {
        return jobs.add(TEAM, new NewJob(type, "{}", 0, maxAttempts, null, null)).job().id();
    }

    /** Makes it look as if the worker crashed a minute ago. */
    private static void goQuiet(Job job) {
        jdbc.update("UPDATE jobs SET heartbeat_at = now() - interval '1 minute' WHERE id = ?", job.id());
    }

    private static Job job(UUID id) {
        return jobs.find(TEAM, id).orElseThrow();
    }

    private static JobStatus status(UUID id) {
        return job(id).status();
    }

    private static void waitFor(BooleanSupplier condition) {
        long deadline = System.nanoTime() + Duration.ofSeconds(90).toNanos();
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                fail("Still not true after 90 seconds");
            }
            try {
                Thread.sleep(25);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
