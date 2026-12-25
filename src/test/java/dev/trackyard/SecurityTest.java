package dev.trackyard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.CookieManager;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Starts the whole app and talks to it like a browser and like an app with an API key. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "management.server.port=0", "trackyard.accounts.demo=true"})
class SecurityTest {

    private static final PostgreSQLContainer POSTGRES = TestDatabase.start();
    private static int people;

    @Value("${local.server.port}")
    private int port;
    private Browser ann;
    private Browser bob;

    @DynamicPropertySource
    static void useTestDatabase(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @BeforeEach
    void signUpTwoTeams() throws Exception {
        ann = new Browser();
        bob = new Browser();
        ann.signUp();
        bob.signUp();
    }

    @Test
    void strangersOnlyGetThePageItself() throws Exception {
        Browser stranger = new Browser();
        for (String path : new String[] {"/api/jobs", "/api/stats", "/api/workflows", "/api/team", "/api/events"}) {
            assertEquals(401, stranger.get(path).statusCode(), path);
        }
        assertEquals(204, stranger.get("/api/auth/me").statusCode());
        assertEquals(401, stranger.post("/api/jobs", "{\"type\":\"demo.sleep\"}").statusCode());
        assertEquals(200, stranger.get("/readyz").statusCode());
        assertEquals(404, stranger.get("/actuator/prometheus").statusCode()); // only on the private port
        // Spring must not start sessions of its own
        assertTrue(stranger.cookies.getCookieStore().getCookies().stream()
                .noneMatch(cookie -> cookie.getName().equals("JSESSIONID")));
    }

    @Test
    void anotherTeamsJobLooksLikeItDoesNotExist() throws Exception {
        HttpResponse<String> added = ann.post("/api/jobs", "{\"type\":\"demo.sleep\",\"payload\":{\"seconds\":0}}");
        assertEquals(201, added.statusCode());
        String path = "/api/jobs/" + field(added, "id");
        assertEquals(200, ann.get(path).statusCode());
        assertEquals(404, bob.get(path).statusCode());
        assertEquals(404, bob.post(path + "/retry", "").statusCode());
        assertEquals(200, ann.get(path + "/log").statusCode());
        assertEquals(404, bob.get(path + "/log").statusCode());
        assertEquals("[]", bob.get("/api/jobs").body());
    }

    @Test
    void changesWithoutTheCsrfTokenAreRefused() throws Exception {
        ann.sendCsrf = false; // what a request from another website looks like
        assertEquals(403, ann.post("/api/jobs", "{\"type\":\"demo.sleep\"}").statusCode());
    }

    @Test
    void csrfTokenStaysTheSameWhileLoggedIn() throws Exception {
        ann.get("/api/jobs");
        String before = ann.cookie("XSRF-TOKEN").getValue();
        for (int i = 0; i < 3; i++) {
            ann.get("/api/jobs");
            assertEquals(201, ann.post("/api/jobs", "{\"type\":\"demo.sleep\",\"payload\":{\"seconds\":0}}").statusCode());
        }
        // If it changed, requests that overlap would refuse each other
        assertEquals(before, ann.cookie("XSRF-TOKEN").getValue());
    }

    @Test
    void apiKeyCanSendJobsButNotManageTheTeam() throws Exception {
        HttpResponse<String> created = ann.post("/api/team/keys", "{\"name\":\"my app\"}");
        assertEquals(201, created.statusCode());
        Browser app = new Browser();
        app.apiKey = field(created, "secret");
        assertEquals(201, app.post("/api/jobs", "{\"type\":\"demo.sleep\"}").statusCode());
        assertEquals(403, app.get("/api/team").statusCode());
        assertEquals(403, app.post("/api/team/keys", "{\"name\":\"more\"}").statusCode());
        app.apiKey = "ty_wrong";
        assertEquals(401, app.get("/api/jobs").statusCode());
    }

    @Test
    void membersCannotManageTheTeam() throws Exception {
        String invite = field(ann.post("/api/team/invites", ""), "token");
        Browser member = new Browser();
        assertEquals(201, member.signUp(invite).statusCode());
        assertEquals(200, member.get("/api/team").statusCode());
        assertEquals(403, member.post("/api/team/keys", "{\"name\":\"x\"}").statusCode());
        assertEquals(403, member.post("/api/team/invites", "").statusCode());
        assertEquals(403, member.get("/api/team/alerts").statusCode());
        assertEquals(403, member.put("/api/team/alerts", "{}").statusCode());
    }

    @Test
    void slackAddressIsCheckedAndNeverShown() throws Exception {
        String path = "/api/team/alerts";
        for (String wrong : new String[] {"http://db:5432", "https://example.com/hook", "https://hooks.slack.com.evil.example/x"}) {
            assertEquals(400, ann.put(path, "{\"slackUrl\":\"" + wrong + "\"}").statusCode(), wrong);
        }
        assertEquals(400, ann.put(path, "{\"emails\":\"ann@example.com\"}").statusCode()); // no email server here
        HttpResponse<String> saved = ann.put(path, "{\"slackUrl\":\"https://hooks.slack.com/services/T1/B1/hidden\"}");
        assertEquals(200, saved.statusCode());
        assertTrue(saved.body().contains("\"slack\":true"), saved.body());
        assertTrue(ann.put(path, "{}").body().contains("\"slack\":true")); // left out means keep it
        assertTrue(!ann.get(path).body().contains("hidden"), ann.get(path).body());
        assertTrue(bob.get(path).body().contains("\"slack\":false"));
        assertTrue(ann.put(path, "{\"slackUrl\":\"\"}").body().contains("\"slack\":false"));
        assertTrue(!ann.get("/api/job-types").body().contains("alert.send"));
    }

    @Test
    void demoVisitorsGetInButHaveLimits() throws Exception {
        Browser visitor = new Browser();
        HttpResponse<String> started = visitor.post("/api/auth/demo", "");
        assertEquals(201, started.statusCode());
        assertEquals(200, visitor.get("/api/runs/" + field(started, "runId")).statusCode());
        assertEquals(404, ann.get("/api/runs/" + field(started, "runId")).statusCode());
        assertEquals(403, visitor.post("/api/team/invites", "").statusCode());
        assertEquals(403, visitor.post("/api/jobs", "{\"type\":\"http.request\"}").statusCode());
        assertEquals(403, visitor.post("/api/jobs", "{\"type\":\"email.send\"}").statusCode());
        assertEquals(403, visitor.put("/api/team/alerts", "{}").statusCode());
        assertTrue(visitor.get("/api/help").body().contains("OFF"));

        String step = "{\"name\":\"s%d\",\"type\":\"demo.sleep\",\"payload\":{\"seconds\":0}}";
        String steps = IntStream.range(0, 100).mapToObj(step::formatted).collect(Collectors.joining(","));
        String workflow = field(visitor.post("/api/workflows", "{\"name\":\"big\",\"steps\":[" + steps + "]}"), "id");
        for (int i = 0; i < 4; i++) {
            assertEquals(201, visitor.post("/api/workflows/" + workflow + "/runs", "").statusCode());
        }
        assertEquals(429, visitor.post("/api/workflows/" + workflow + "/runs", "").statusCode());
    }

    @Test
    void schedulesAreCheckedAndWorkflowsCanBeDeleted() throws Exception {
        String workflow = """
                {"name":"nightly","steps":[{"name":"a","type":"demo.sleep","payload":{"seconds":30}}],
                 "schedule":{"cron":"%s","zone":"Asia/Kolkata"}}""";
        assertEquals(400, ann.post("/api/workflows", workflow.formatted("every night")).statusCode());
        HttpResponse<String> created = ann.post("/api/workflows", workflow.formatted("0 3 * * *"));
        assertEquals(201, created.statusCode());
        field(created, "nextRunAt");

        String path = "/api/workflows/" + field(created, "id");
        String run = "/api/runs/" + field(ann.post(path + "/runs", ""), "id");
        assertEquals(404, bob.post(run + "/cancel", "").statusCode());
        assertEquals("CANCELLED", field(ann.post(run + "/cancel", ""), "status"));
        assertEquals(409, ann.post(run + "/cancel", "").statusCode());
        assertEquals(404, bob.delete(path).statusCode());
        assertEquals(204, ann.delete(path).statusCode());
        assertEquals(404, ann.get(run).statusCode());
    }

    @Test
    void aiHelpIsOptional() throws Exception {
        assertTrue(ann.get("/api/help").body().contains("NO_KEY"));
        String job = "/api/jobs/" + field(ann.post("/api/jobs",
                "{\"type\":\"demo.flaky\",\"payload\":{\"failures\":1},\"maxAttempts\":1}"), "id");
        for (int i = 0; i < 100 && !ann.get(job).body().contains("DEAD"); i++) {
            Thread.sleep(100);
        }
        HttpResponse<String> answer = ann.post(job + "/explain", "");
        assertEquals(409, answer.statusCode());
        assertTrue(answer.body().contains("TRACKYARD_AI_KEY"));
        assertEquals(404, bob.post(job + "/explain", "").statusCode());
    }

    @Test
    void onlyTheOwnerOfAPasswordCanChangeIt() throws Exception {
        String change = "{\"current\":\"%s\",\"next\":\"a better password\"}";
        assertEquals(401, new Browser().post("/api/auth/password", change.formatted("x")).statusCode());
        assertEquals(403, ann.post("/api/auth/password", change.formatted("wrong one")).statusCode());
        assertEquals(204, ann.post("/api/auth/password", change.formatted("correct horse battery")).statusCode());
        assertEquals(200, ann.get("/api/jobs").statusCode());
    }

    @Test
    void examplesRunAndShowUpInTheOverview() throws Exception {
        assertEquals(201, ann.post("/api/workflows/examples?zone=Asia/Kolkata", "").statusCode());
        assertEquals(201, ann.post("/api/workflows/examples", "").statusCode()); // again adds nothing
        HttpResponse<String> list = ann.get("/api/workflows");
        assertEquals(2, list.body().split("\"createdAt\"").length - 1);
        // The list is sorted by name, so the first one is the import with a mistake
        String run = "/api/runs/" + field(ann.post("/api/workflows/" + field(list, "id") + "/runs", ""), "id");
        for (int i = 0; i < 100 && !ann.get(run).body().contains("\"FAILED\""); i++) {
            Thread.sleep(100);
        }
        assertTrue(ann.get(run).body().contains("isn't a number"), ann.get(run).body());
        String activity = ann.get("/api/activity").body();
        assertTrue(activity.contains("\"failed\":1"), activity);
        assertTrue(bob.get("/api/activity?period=day").body().contains("\"typicalMillis\":null"));
    }

    @Test
    void emailIsOptional() throws Exception {
        assertTrue(ann.get("/api/auth/options").body().contains("\"reset\":false"));
        assertEquals(404, ann.post("/api/auth/forgot", "{\"email\":\"ann@example.com\"}").statusCode());
        assertEquals(400, ann.post("/api/auth/reset", "{\"token\":\"x\",\"password\":\"long enough\"}").statusCode());
        assertTrue(!ann.get("/api/job-types").body().contains("email.send"));
    }

    @Test
    void loggingOutEndsTheSession() throws Exception {
        assertEquals(200, ann.get("/api/jobs").statusCode());
        HttpCookie session = ann.cookie("session");
        assertTrue(session.isHttpOnly());
        assertEquals(204, ann.post("/api/auth/logout", "").statusCode());
        ann.cookies.getCookieStore().add(ann.uri("/"), session); // a stolen copy must not work either
        assertEquals(401, ann.get("/api/jobs").statusCode());
    }

    private static String field(HttpResponse<String> response, String name) {
        Matcher matcher = Pattern.compile("\"" + name + "\"\\s*:\\s*\"([^\"]+)\"").matcher(response.body());
        assertTrue(matcher.find(), response.statusCode() + " " + response.body());
        return matcher.group(1);
    }

    /** Keeps cookies and sends the CSRF token back, like the dashboard does. */
    private class Browser {

        private final CookieManager cookies = new CookieManager();
        private final HttpClient client = HttpClient.newBuilder().cookieHandler(cookies).build();
        private boolean sendCsrf = true;
        private String apiKey;

        void signUp() throws Exception {
            assertEquals(201, signUp(null).statusCode());
        }

        HttpResponse<String> signUp(String invite) throws Exception {
            String team = invite == null ? "\"teamName\":\"Team\"" : "\"invite\":\"" + invite + "\"";
            return post("/api/auth/signup", "{\"email\":\"person" + people++
                    + "@example.com\",\"password\":\"correct horse battery\"," + team + "}");
        }

        HttpResponse<String> get(String path) throws Exception {
            return send(HttpRequest.newBuilder(uri(path)).GET());
        }

        HttpResponse<String> post(String path, String body) throws Exception {
            return change(HttpRequest.newBuilder(uri(path)).POST(BodyPublishers.ofString(body))
                    .header("Content-Type", "application/json"));
        }

        HttpResponse<String> put(String path, String body) throws Exception {
            return change(HttpRequest.newBuilder(uri(path)).PUT(BodyPublishers.ofString(body))
                    .header("Content-Type", "application/json"));
        }

        HttpResponse<String> delete(String path) throws Exception {
            return change(HttpRequest.newBuilder(uri(path)).DELETE());
        }

        private HttpResponse<String> change(HttpRequest.Builder request) throws Exception {
            if (sendCsrf && apiKey == null) {
                get("/api/auth/me"); // sets the cookie
                request.header("X-XSRF-TOKEN", cookie("XSRF-TOKEN").getValue());
            }
            return send(request);
        }

        HttpCookie cookie(String name) {
            return cookies.getCookieStore().getCookies().stream()
                    .filter(cookie -> cookie.getName().equals(name)).findFirst().orElseThrow();
        }

        URI uri(String path) {
            return URI.create("http://localhost:" + port + path);
        }

        private HttpResponse<String> send(HttpRequest.Builder request) throws Exception {
            if (apiKey != null) {
                request.header("Authorization", "Bearer " + apiKey);
            }
            return client.send(request.build(), BodyHandlers.ofString());
        }
    }
}
