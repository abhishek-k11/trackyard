package dev.trackyard.job;

/** Where a job says what it is doing. People see it live on the dashboard, so leave secrets out. */
@FunctionalInterface
public interface JobLog {

    void write(String line);
}
