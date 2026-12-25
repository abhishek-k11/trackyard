package dev.trackyard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import dev.trackyard.ai.AiProperties;
import dev.trackyard.ai.FailureHelper;
import dev.trackyard.ai.FailureHelper.Explanation;
import dev.trackyard.ai.FailureHelper.HelpFailedException;
import dev.trackyard.job.Job;
import dev.trackyard.job.JobNews;
import dev.trackyard.job.JobRepository;
import dev.trackyard.job.NewJob;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Uses a small web server in place of the real AI, so the tests need no key and cost nothing. */
class FailureHelperTest {

    private static final UUID TEAM = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final Explanation GOOD =
            new Explanation("The shop is down.", "It answered 500.", List.of("Check the shop", "Retry"), true);
    private static JdbcTemplate jdbc;
    private static JobRepository jobs;

    private final JsonMapper json = new JsonMapper();
    private HttpServer server;
    private int status = 200;
    private String stopReason = "end_turn";
    private String sent;
    private String authorization;

    @BeforeAll
    static void startDatabase() {
        DataSource dataSource = TestDatabase.create();
        jdbc = new JdbcTemplate(dataSource);
        jobs = new JobRepository(jdbc, new TransactionTemplate(new DataSourceTransactionManager(dataSource)),
                new JobNews(jdbc));
    }

    @BeforeEach
    void startServer() throws IOException {
        jdbc.update("DELETE FROM jobs");
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/messages", exchange -> {
            sent = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            authorization = exchange.getRequestHeaders().getFirst("Authorization");
            byte[] answer = json.writeValueAsString(status == 200
                    ? Map.of("stop_reason", stopReason, "content", List.of(
                            Map.of("type", "thinking", "thinking", ""),
                            Map.of("type", "text", "text", json.writeValueAsString(GOOD))))
                    : Map.of("type", "error", "error", Map.of("type", "x", "message", "no")))
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, answer.length);
            exchange.getResponseBody().write(answer);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void explainsAndRemembersUntilTheErrorChanges() throws Exception {
        Job job = failed("{}", "The server answered 500");
        assertTrue(helper().find(job).isEmpty());
        assertEquals(GOOD, helper().explain(job));
        assertEquals("Bearer my-key", authorization);
        assertTrue(sent.contains("The server answered 500"));
        assertEquals(GOOD, helper().find(job).orElseThrow());

        jobs.revive(TEAM, job.id());
        jobs.bury(jobs.claim("w", 1).getFirst(), "Something else");
        Job again = jobs.find(TEAM, job.id()).orElseThrow();
        assertTrue(helper().find(again).isEmpty());
        helper().explain(again);
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM failure_explanations", Integer.class));
    }

    @Test
    void secretsAreNotSent() throws Exception {
        helper().explain(failed("""
                {"url": "https://bob:S3CRET1@shop.example/pay?api_key=S3CRET2&page=7",
                 "headers": {"Authorization": "Bearer S3CRET3", "X-Api-Key": "S3CRET4", "X-Shop": "seven"},
                 "body": {"dbPassword": "S3CRET5", "note": "token=S3CRET6", "list": [{"client_secret": ["S3CRET7"]}],
                          "raw": "{\\"password\\": \\"S3CRET8\\"}"}}""",
                "401 for Bearer S3CRET9 with password: S3CRET10 at /login"));
        assertFalse(sent.contains("S3CRET"), sent);
        for (String useful : List.of("shop.example/pay", "page=7", "seven", "401 for", "at /login")) {
            assertTrue(sent.contains(useful), useful + " is missing from " + sent);
        }
    }

    @Test
    void problemsAreExplainedToTheUser() {
        Job job = failed("{}", "broken");
        for (Map.Entry<Integer, String> problem : Map.of(401, "key was refused", 402, "billing", 429, "limit",
                529, "busy", 400, "error 400").entrySet()) {
            status = problem.getKey();
            String message = assertThrows(HelpFailedException.class, () -> helper().explain(job)).getMessage();
            assertTrue(message.contains(problem.getValue()), message);
        }
        status = 200;
        stopReason = "max_tokens"; // cut off, so it must not be shown or kept
        assertThrows(HelpFailedException.class, () -> helper().explain(job));
        server.stop(0);
        assertThrows(HelpFailedException.class, () -> helper().explain(job));
        assertTrue(helper().find(job).isEmpty());
    }

    @Test
    void worksWithoutAKeyAndNeverPrintsOne() {
        assertFalse(new FailureHelper(new AiProperties(" ", "m", "u"), jdbc, json).isReady());
        assertTrue(helper().isReady());
        assertFalse(new AiProperties("my-key", "m", "u").toString().contains("my-key"));
    }

    private FailureHelper helper() {
        return new FailureHelper(new AiProperties("my-key", "some-model",
                "http://127.0.0.1:" + server.getAddress().getPort()), jdbc, json);
    }

    private static Job failed(String payload, String error) {
        UUID id = jobs.add(TEAM, new NewJob("x", payload, 0, 1, null, null)).job().id();
        jobs.bury(jobs.claim("w", 1).getFirst(), error);
        return jobs.find(TEAM, id).orElseThrow();
    }
}
