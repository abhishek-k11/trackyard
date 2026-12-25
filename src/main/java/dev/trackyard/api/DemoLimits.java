package dev.trackyard.api;

import dev.trackyard.account.Caller;
import dev.trackyard.handlers.EmailHandler;
import dev.trackyard.handlers.HttpHandler;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Keeps a single visitor from filling up the demo server. Normal teams have no limits. */
@Component
public class DemoLimits {

    private static final int MAX_JOBS = 500;
    private static final int MAX_WORKFLOWS = 20;

    private final JdbcTemplate jdbc;

    public DemoLimits(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    void checkJobs(Caller caller, int more) {
        check(caller, "jobs", more, MAX_JOBS);
    }

    void checkWorkflows(Caller caller) {
        check(caller, "workflows", 1, MAX_WORKFLOWS);
    }

    /** Visitors could misuse the server to send requests or emails to others. */
    boolean allows(Caller caller, String jobType) {
        return !caller.demo() || !Set.of(HttpHandler.TYPE, EmailHandler.TYPE).contains(jobType);
    }

    void checkType(Caller caller, String jobType) {
        if (!allows(caller, jobType)) {
            refuseInDemo(caller);
        }
    }

    void refuseInDemo(Caller caller) {
        if (caller.demo()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This isn't available in the demo");
        }
    }

    private void check(Caller caller, String table, int more, int max) {
        if (!caller.demo()) {
            return;
        }
        int now = jdbc.queryForObject(
                "SELECT count(*) FROM " + table + " WHERE team_id = ?", Integer.class, caller.teamId());
        if (now + more > max) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "A demo can have up to " + max + " " + table + ". Run Trackyard yourself to go further.");
        }
    }
}
