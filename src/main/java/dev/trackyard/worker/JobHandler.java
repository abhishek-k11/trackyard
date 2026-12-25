package dev.trackyard.worker;

import dev.trackyard.job.Job;
import dev.trackyard.job.JobLog;

/**
 * The code that does one type of job. To add a new type, write a class that
 * implements this and mark it with {@code @Component}.
 *
 * <p>A job can run more than once, for example if a worker crashes just before
 * saving the result. Handlers must be safe to repeat.
 */
public interface JobHandler {

    /** The job type this handles, such as "email.send". */
    String type();

    /** False hides the type in the dashboard's lists, for example because a setting it needs is missing. */
    default boolean isReady() {
        return true;
    }

    /** JSON shown in the dashboard as a starting point for this type. */
    default String examplePayload() {
        return "{}";
    }

    /**
     * Does the work. Returning means success. Throwing means failure, and the
     * job is retried unless it throws {@link PermanentJobException}.
     *
     * <p>The thread is interrupted when the job runs too long or the worker
     * shuts down, so long loops should check for that.
     *
     * @param log shown live on the dashboard. Write what a person would want to know
     * @return anything that can be written as JSON, or null. Later steps of a
     *         workflow can use it (see StepInputs)
     */
    Object run(Job job, JobLog log) throws Exception;
}
