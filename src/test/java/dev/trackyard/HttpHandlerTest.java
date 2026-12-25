package dev.trackyard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import dev.trackyard.handlers.HttpHandler;
import dev.trackyard.handlers.HttpProperties;
import dev.trackyard.job.Job;
import dev.trackyard.job.JobLog;
import dev.trackyard.job.JobStatus;
import dev.trackyard.worker.PermanentJobException;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Calls a small web server that repeats what it was sent. */
class HttpHandlerTest {

    private final HttpHandler open = new HttpHandler(new JsonMapper(), new HttpProperties(true));
    private final HttpHandler safe = new HttpHandler(new JsonMapper(), new HttpProperties(false));
    private final List<String> lines = new ArrayList<>();
    private final JobLog log = lines::add;
    private HttpServer server;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String answer = path.equals("/big") ? "x".repeat(100_000)
                    : "{\"method\":\"" + exchange.getRequestMethod() + "\",\"type\":\""
                    + exchange.getRequestHeaders().getFirst("Content-Type") + "\",\"key\":\""
                    + exchange.getRequestHeaders().getFirst("Idempotency-Key") + "\",\"sent\":"
                    + new JsonMapper().writeValueAsString(
                            new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)) + "}";
            int status = path.matches("/\\d+") ? Integer.parseInt(path.substring(1)) : 200;
            byte[] bytes = answer.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Location", "/");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void sendsJsonAndReturnsTheAnswer() throws Exception {
        Job job = job("{\"method\":\"post\",\"url\":\"" + url("/") + "\",\"body\":{\"a\":1}}");
        assertEquals(Map.of("status", 200, "body", Map.of("method", "POST", "type", "application/json",
                "key", job.id().toString(), "sent", "{\"a\":1}")), open.run(job, log));
    }

    @Test
    void theLogLeavesOutTheQuery() throws Exception {
        open.run(get(url("/orders?key=secret")), log);
        assertTrue(lines.getFirst().endsWith("/orders"), lines.toString());
        assertTrue(lines.getLast().startsWith("The server answered 200"), lines.toString());
    }

    @Test
    void onlyProblemsOfTheServerAreWorthARetry() {
        for (int status : new int[] {500, 503, 429}) {
            assertThrows(IOException.class, () -> open.run(get(url("/" + status)), log), "" + status);
        }
        for (int status : new int[] {400, 404, 302}) {
            assertThrows(PermanentJobException.class, () -> open.run(get(url("/" + status)), log), "" + status);
        }
        assertThrows(PermanentJobException.class, () -> open.run(get(url("/big")), log));
        assertThrows(PermanentJobException.class, () -> open.run(job("{}"), log));
        assertThrows(PermanentJobException.class, () -> open.run(get("file:///etc/passwd"), log));
    }

    @Test
    void privateAddressesAreRefused() {
        for (String host : new String[] {"127.0.0.1", "localhost", "10.0.0.1", "172.17.0.1", "192.168.1.1",
            "169.254.169.254", "100.64.0.1", "0.0.0.0", "[::1]", "[fd00::1]", "[fe80::1]", "[::ffff:10.0.0.1]",
            "2130706433"}) {
            String message = assertThrows(PermanentJobException.class,
                    () -> safe.run(get("http://" + host + "/"), log), host).getMessage();
            assertTrue(message.contains("private address"), host + ": " + message);
        }
    }

    private String url(String path) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + path;
    }

    private static Job get(String url) {
        return job("{\"url\":\"" + url + "\"}");
    }

    private static Job job(String payload) {
        return new Job(UUID.randomUUID(), HttpHandler.TYPE, payload, JobStatus.RUNNING, 0, 1, 1, null, null, null,
                null, null, null, null, null, null, null, UUID.randomUUID());
    }
}
