package dev.trackyard.worker;

import dev.trackyard.job.Job;
import dev.trackyard.job.JobLogs;
import dev.trackyard.job.JobNews;
import dev.trackyard.job.JobRepository;
import dev.trackyard.job.JobStatus;
import dev.trackyard.job.NewsListener;
import dev.trackyard.worker.JobMetrics.Outcome;
import dev.trackyard.worker.RunningJob.StopReason;
import dev.trackyard.workflow.StepInputs;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Takes jobs from the queue and runs them, each on its own virtual thread.
 *
 * <p>Two loops run side by side:
 * <ul>
 *   <li>the poll loop claims jobs whenever there is a free slot. When the queue is empty it
 *       sleeps until news of a job arrives, and looks by itself now and then
 *   <li>the heartbeat loop reports running jobs as alive, stops ones that take
 *       too long, and takes back jobs from workers that crashed
 * </ul>
 */
@Component
@ConditionalOnProperty(name = "trackyard.worker.enabled", havingValue = "true", matchIfMissing = true)
public class Worker implements SmartLifecycle, NewsListener.Audience {

    private static final Logger log = LoggerFactory.getLogger(Worker.class);
    private static final int MAX_RESULT = 64 * 1024;
    private static final Pattern ZERO_CHARACTER = Pattern.compile("(?<!\\\\)((?:\\\\\\\\)*)\\\\u0000");

    private final JobRepository jobs;
    private final JobHandlers handlers;
    private final StepInputs inputs;
    private final JsonMapper json;
    private final WorkerProperties settings;
    private final DataSource dataSource;
    private final JobMetrics metrics;
    private final JobLogs logs;
    private final String id = hostName() + "-" + UUID.randomUUID().toString().substring(0, 8);

    private final Semaphore slots;
    private final Set<RunningJob> running = ConcurrentHashMap.newKeySet();
    /** Gets a permit when there may be a new job. */
    private final Semaphore wakeUps = new Semaphore(0);
    private volatile boolean stopping;
    private NewsListener listener;
    private ScheduledExecutorService heartbeats;
    private Thread poller;

    public Worker(JobRepository jobs, JobHandlers handlers, StepInputs inputs, JsonMapper json,
            WorkerProperties settings, DataSource dataSource, JobMetrics metrics, JobLogs logs) {
        this.jobs = jobs;
        this.handlers = handlers;
        this.inputs = inputs;
        this.json = json;
        this.settings = settings;
        this.dataSource = dataSource;
        this.metrics = metrics;
        this.logs = logs;
        this.slots = new Semaphore(settings.concurrency());
    }

    public String id() {
        return id;
    }

    @Override
    public void start() {
        long interval = settings.heartbeatInterval().toMillis();
        heartbeats = Executors.newSingleThreadScheduledExecutor();
        heartbeats.scheduleWithFixedDelay(this::heartbeat, interval, interval, TimeUnit.MILLISECONDS);
        metrics.watch(settings.concurrency(), running::size, handlers.types());
        listener = new NewsListener(dataSource, JobNews.READY, this);
        poller = Thread.ofPlatform().name("job-poller").start(this::poll);
        log.info("Worker {} started with {} slots for {}", id, settings.concurrency(), handlers.types());
    }

    // --- Poll loop

    private void poll() {
        while (!stopping) {
            int wanted = takeFreeSlots();
            int claimed = 0;
            try {
                if (wanted > 0) {
                    wakeUps.drainPermits(); // news from here on means looking again
                    List<Job> batch = jobs.claim(id, wanted);
                    claimed = batch.size();
                    batch.forEach(this::launch);
                }
            } catch (RuntimeException e) {
                log.error("Could not claim jobs, will try again", e);
            } finally {
                slots.release(Math.max(0, wanted - claimed));
            }
            // A full batch means more jobs may be waiting, so look again at once
            if (claimed < wanted) {
                sleepUntilNews();
            }
        }
    }

    /** Waits for at least one free slot, then takes all of them. Returns 0 if none came free. */
    private int takeFreeSlots() {
        try {
            if (!slots.tryAcquire(settings.pollInterval().toMillis(), TimeUnit.MILLISECONDS)) {
                return 0;
            }
            return 1 + slots.drainPermits();
        } catch (InterruptedException e) {
            return 0;
        }
    }

    private void launch(Job job) {
        RunningJob run = new RunningJob(job);
        running.add(run);
        metrics.started(job);
        Thread.ofVirtual().name("job-" + job.id()).start(() -> execute(run));
    }

    // --- Running one job

    private void execute(RunningJob run) {
        try {
            Job job = null;
            String result = null;
            Throwable error = null;
            try {
                job = inputs.fill(run.job);
            } catch (IllegalArgumentException e) {
                error = new PermanentJobException(e.getMessage());
            }
            run.begin();
            if (error == null) {
                try {
                    result = toJson(handlers.get(job.type()).run(job, logs.open(job)));
                } catch (Throwable e) {
                    error = e;
                }
            }
            saveResult(run, run.finish(), result, error);
        } catch (RuntimeException e) {
            // Heartbeats stop now, so the job is recovered and run again
            log.error("Could not save the result of job {}", run.job.id(), e);
        } finally {
            running.remove(run);
            slots.release();
        }
    }

    private String toJson(Object result) {
        if (result == null) {
            return null;
        }
        // PostgreSQL can't store a zero character, not even written as an escape
        String text = ZERO_CHARACTER.matcher(json.writeValueAsString(result)).replaceAll("$1");
        if (text.length() > MAX_RESULT) {
            throw new PermanentJobException("The result is larger than " + MAX_RESULT / 1024 + " KB");
        }
        return text;
    }

    private void saveResult(RunningJob run, StopReason stopReason, String result, Throwable error) {
        Job job = run.job;
        boolean saved;
        Outcome outcome;
        if (stopReason == StopReason.LOST) {
            saved = false;
            outcome = Outcome.LOST;
        } else if (error == null) {
            saved = jobs.complete(job, result);
            outcome = Outcome.COMPLETED;
            log.debug("Job {} ({}) completed in {} ms", job.id(), job.type(), run.elapsed().toMillis());
        } else if (stopReason == StopReason.SHUTTING_DOWN) {
            saved = jobs.release(job);
            outcome = Outcome.HANDED_BACK;
            log.info("Job {} handed back because this worker is stopping", job.id());
        } else {
            String message = stopReason == StopReason.TIMED_OUT
                    ? "Timed out after " + settings.jobTimeout().toSeconds() + " seconds"
                    // These messages are written for the user, so they need no class name
                    : error instanceof PermanentJobException ? error.getMessage() : error.toString();
            boolean dead = error instanceof PermanentJobException || job.attempts() >= job.maxAttempts();
            saved = saveFailure(job, message, dead);
            outcome = dead ? Outcome.DEAD : Outcome.RETRIED;
        }
        metrics.finished(job, saved ? outcome : Outcome.LOST, run.elapsed());
        if (!saved) {
            log.warn("Job {} was cancelled or given to another run, so this result was dropped", job.id());
        }
    }

    private boolean saveFailure(Job job, String message, boolean dead) {
        if (dead) {
            log.warn("Job {} ({}) is dead after attempt {}: {}", job.id(), job.type(), job.attempts(), message);
            logs.write(job, "Failed: " + message);
            return jobs.bury(job, message);
        }
        Duration delay = settings.retryDelay(job.attempts());
        log.warn("Job {} ({}) failed attempt {} of {}, retrying in {} ms: {}", job.id(), job.type(),
                job.attempts(), job.maxAttempts(), delay.toMillis(), message);
        logs.write(job, "Attempt " + job.attempts() + " of " + job.maxAttempts() + " failed: " + message
                + ". Trying again in " + Math.max(1, delay.toSeconds()) + " s");
        return jobs.retryLater(job, message, delay);
    }

    // --- Heartbeat loop

    private void heartbeat() {
        try {
            for (RunningJob run : running) {
                if (run.elapsed().compareTo(settings.jobTimeout()) > 0) {
                    run.stop(StopReason.TIMED_OUT);
                }
                if (!jobs.heartbeat(run.job)) {
                    run.stop(StopReason.LOST);
                }
            }
            List<Job> recovered = jobs.recoverAbandoned(settings.abandonedAfter());
            metrics.recovered(recovered.size());
            for (Job job : recovered) {
                log.warn("Recovered job {}: {}{}", job.id(), job.lastError(),
                        job.status() == JobStatus.DEAD ? " (no attempts left)" : "");
                logs.write(job, job.lastError()
                        + (job.status() == JobStatus.DEAD ? ". No attempts are left" : ". Another worker takes over"));
            }
        } catch (RuntimeException e) {
            // Must not escape, or the scheduler would never run this again
            log.error("Heartbeat failed, will try again", e);
        }
    }

    // --- Shutdown

    /** Stops taking jobs, lets running ones finish, then hands back whatever is left. */
    @Override
    public void stop() {
        log.info("Worker {} stopping with {} running jobs", id, running.size());
        stopping = true;
        listener.close();
        wakeUps.release();
        try {
            poller.join();
            waitUntilIdle(settings.shutdownTimeout());
            running.forEach(run -> run.stop(StopReason.SHUTTING_DOWN));
            waitUntilIdle(Duration.ofSeconds(5));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        heartbeats.shutdownNow();
    }

    @Override
    public boolean isRunning() {
        return poller != null && !stopping;
    }

    private void waitUntilIdle(Duration limit) throws InterruptedException {
        long deadline = System.nanoTime() + limit.toNanos();
        while (!running.isEmpty() && System.nanoTime() < deadline) {
            Thread.sleep(50);
        }
    }

    /** Also wakes up on its own, for retries and jobs with a start time. */
    private void sleepUntilNews() {
        try {
            wakeUps.tryAcquire(settings.pollInterval().toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void connected() {
        wakeUps.release();
    }

    @Override
    public void news(Set<String> messages) {
        wakeUps.release();
    }

    private static String hostName() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (UnknownHostException e) {
            return "worker";
        }
    }
}
