package dev.trackyard.job;

public enum JobStatus {
    /** A workflow step that waits for other steps to complete. */
    BLOCKED,
    /** Waiting to run, either for the first time or for a retry. */
    PENDING,
    RUNNING,
    COMPLETED,
    /** Failed too many times. It stays here until someone retries it. */
    DEAD,
    /** A workflow step that won't run, because a step before it is DEAD. */
    CANCELLED
}
