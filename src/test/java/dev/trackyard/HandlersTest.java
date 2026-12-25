package dev.trackyard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.trackyard.email.EmailProperties;
import dev.trackyard.email.Mailer;
import dev.trackyard.handlers.EmailHandler;
import dev.trackyard.handlers.TableHandler;
import dev.trackyard.handlers.TextHandler;
import dev.trackyard.job.Job;
import dev.trackyard.job.JobLog;
import dev.trackyard.job.JobStatus;
import dev.trackyard.worker.PermanentJobException;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** The job types that need no database. */
class HandlersTest {

    private final JsonMapper json = new JsonMapper();
    private final List<String> lines = new ArrayList<>();
    private final JobLog log = lines::add;

    @Test
    void addsUpCsvPerGroup() {
        assertEquals("{\"rows\":4,\"total\":260.5,\"average\":65.13,\"groups\":["
                + "{\"name\":\"Delhi, North\",\"rows\":2,\"total\":180,\"average\":90},"
                + "{\"name\":\"Pune\",\"rows\":2,\"total\":80.5,\"average\":40.25}]}", summary("""
                {"table": "city, amount\\r\\nPune,80.50\\n\\"Delhi, North\\",120\\n\\nPune,0\\n\\"Delhi, North\\",60\\n",
                 "groupBy": "city", "sum": "amount"}"""));
    }

    @Test
    void addsUpAListOfObjects() {
        assertEquals("{\"rows\":2,\"total\":300,\"average\":150}",
                summary("{\"table\": [{\"n\": 100}, {\"n\": \"200\"}], \"sum\": \"n\"}"));
    }

    @Test
    void saysWhatIsWrongWithATable() {
        assertTrue(problem("{\"table\": \"a,b\\n1,2\\n3,free\", \"sum\": \"b\"}").contains("Row 2: 'free' in column 'b'"));
        assertTrue(problem("{\"table\": \"a,b\\n1,2\", \"sum\": \"c\"}").contains("no column 'c'"));
        assertTrue(problem("{\"table\": \"a,b\", \"sum\": \"b\"}").contains("empty"));
        assertTrue(problem("{\"table\": \"a\\n\\\"1\", \"sum\": \"a\"}").contains("never closed"));
        assertTrue(problem("{\"table\": [1], \"sum\": \"a\"}").contains("list of objects"));
        assertTrue(problem("{}").contains("empty"));
    }

    @Test
    void writesText() {
        assertEquals("Hello", new TextHandler(json).run(job("{\"text\": \"Hello\"}"), log));
    }

    @Test
    void sendsARealEmail() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            CompletableFuture<String> received = CompletableFuture.supplyAsync(() -> receiveOne(server));
            EmailHandler handler = new EmailHandler(json, new Mailer(
                    new EmailProperties("127.0.0.1", server.getLocalPort(), "", "", "trackyard@example.com", "")));
            assertTrue(handler.isReady());
            handler.run(job("""
                    {"to": "ann@example.com, bob@example.com", "subject": "Hi\\r\\nBcc: eve@example.com", "text": "Ready"}"""), log);
            String mail = received.get(10, TimeUnit.SECONDS);
            assertTrue(mail.contains("RCPT TO:<ann@example.com>") && mail.contains("RCPT TO:<bob@example.com>"), mail);
            assertTrue(mail.contains("Subject: Hi Bcc: eve@example.com") && mail.contains("\nReady"), mail);
            assertFalse(mail.contains("RCPT TO:<eve"), mail);
        }
    }

    @Test
    void wrongEmailsAreNotSent() {
        EmailHandler ready = new EmailHandler(json, new Mailer(new EmailProperties("127.0.0.1", 1, "", "", "a@b.cc", "")));
        for (String to : new String[] {"", "ann", "a@b.cc, nobody", "a@b.cc,".repeat(21)}) {
            assertThrows(PermanentJobException.class, () -> ready.run(job("{\"to\": \"" + to + "\"}"), log), to);
        }
        EmailHandler notSetUp = new EmailHandler(json, new Mailer(new EmailProperties("", 587, "", "secret", "", "")));
        assertFalse(notSetUp.isReady());
        assertThrows(PermanentJobException.class, () -> notSetUp.run(job("{\"to\": \"a@b.cc\"}"), log));
        assertFalse(new EmailProperties("h", 1, "u", "secret", "", "").toString().contains("secret"));
    }

    /** Just enough of an email server to take one message. */
    private static String receiveOne(ServerSocket server) {
        try (Socket socket = server.accept();
                BufferedReader in = new BufferedReader(
                        new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                OutputStream out = socket.getOutputStream()) {
            StringBuilder all = new StringBuilder();
            say(out, "220 ready");
            boolean text = false;
            for (String line = in.readLine(); line != null; line = in.readLine()) {
                all.append(line).append('\n');
                if (text && !line.equals(".")) {
                    continue;
                }
                text = line.equals("DATA");
                say(out, text ? "354 go on" : line.equals("QUIT") ? "221 bye" : "250 ok");
            }
            return all.toString();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void say(OutputStream out, String line) throws IOException {
        out.write((line + "\r\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    private String summary(String payload) {
        return json.writeValueAsString(new TableHandler(json).run(job(payload), log));
    }

    private String problem(String payload) {
        return assertThrows(PermanentJobException.class, () -> new TableHandler(json).run(job(payload), log)).getMessage();
    }

    private static Job job(String payload) {
        return new Job(UUID.randomUUID(), "x", payload, JobStatus.RUNNING, 0, 1, 1, null, null, null,
                null, null, null, null, null, null, null, UUID.randomUUID());
    }
}
