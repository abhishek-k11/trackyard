package dev.trackyard.worker;

import dev.trackyard.job.Job;
import java.time.Duration;

/** A job this worker is running right now, and a safe way to stop it early. */
class RunningJob {

    enum StopReason { TIMED_OUT, LOST, SHUTTING_DOWN }

    final Job job;
    private final long startedAt = System.nanoTime();
    private Thread thread;
    private StopReason stopReason;
    private boolean finished;

    RunningJob(Job job) {
        this.job = job;
    }

    Duration elapsed() {
        return Duration.ofNanos(System.nanoTime() - startedAt);
    }

    synchronized void begin() {
        thread = Thread.currentThread();
        if (stopReason != null) {
            thread.interrupt();
        }
    }

    /** Interrupts the handler. Does nothing once the handler has returned. */
    synchronized void stop(StopReason reason) {
        if (finished || stopReason != null) {
            return;
        }
        stopReason = reason;
        if (thread != null) {
            thread.interrupt();
        }
    }

    /**
     * Marks the handler as done and returns why it was stopped, or null.
     *
     * <p>From here on no interrupt can arrive. That matters because interrupting
     * a virtual thread during a database call would close the connection and
     * lose the result.
     */
    synchronized StopReason finish() {
        finished = true;
        Thread.interrupted(); // clears an interrupt the handler didn't notice
        return stopReason;
    }
}
