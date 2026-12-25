package dev.trackyard.handlers;

import dev.trackyard.job.Job;
import dev.trackyard.job.JobLog;
import dev.trackyard.worker.JobHandler;
import dev.trackyard.worker.PermanentJobException;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Calls a web address. Payload:
 * {@code {"method": "POST", "url": "https://...", "headers": {...}, "body": ...}}.
 * The result is {@code {"status": 200, "body": ...}}.
 *
 * <p>Each call carries the job's id as Idempotency-Key, so the other side can
 * recognise a call that is repeated after a crash.
 */
@Component
public class HttpHandler implements JobHandler {

    public static final String TYPE = "http.request";
    private static final int MAX_BODY = 24 * 1024;

    private final JsonMapper json;
    private final HttpProperties settings;
    /** Doesn't follow redirects, because they could lead to an address that isn't allowed. */
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public HttpHandler(JsonMapper json, HttpProperties settings) {
        this.json = json;
        this.settings = settings;
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public String examplePayload() {
        return "{\"method\": \"GET\", \"url\": \"https://api.github.com/zen\"}";
    }

    @Override
    public Object run(Job job, JobLog log) throws Exception {
        HttpRequest request = request(job);
        checkAddress(request.uri());
        // Without the part after the question mark, which often holds a key
        log.write("Calling " + request.method() + " " + request.uri().getScheme() + "://" + request.uri().getHost()
                + request.uri().getRawPath());
        long start = System.nanoTime();
        HttpResponse<InputStream> response = http.send(request, BodyHandlers.ofInputStream());
        String body;
        try (InputStream in = response.body()) {
            byte[] bytes = in.readNBytes(MAX_BODY + 1);
            if (bytes.length > MAX_BODY) {
                throw new PermanentJobException("The answer is larger than " + MAX_BODY / 1024 + " KB");
            }
            body = new String(bytes, StandardCharsets.UTF_8);
        }
        int status = response.statusCode();
        log.write("The server answered " + status + " after " + (System.nanoTime() - start) / 1_000_000 + " ms, with "
                + body.length() + " characters");
        if (status >= 300) {
            String message = "The server answered " + status + ": " + body.substring(0, Math.min(300, body.length()));
            // Trying again only helps when the server is busy or broken, not when the request is wrong
            if (status >= 500 || status == 429 || status == 408) {
                throw new IOException(message);
            }
            throw new PermanentJobException(message);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", status);
        result.put("body", parse(body));
        return result;
    }

    private HttpRequest request(Job job) {
        Map<?, ?> payload = json.readValue(job.payload(), Object.class) instanceof Map<?, ?> fields ? fields : Map.of();
        try {
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(String.valueOf(payload.get("url"))))
                    .timeout(Duration.ofSeconds(60))
                    .header("Idempotency-Key", job.id().toString());
            Object body = payload.get("body");
            Map<?, ?> headers = payload.get("headers") instanceof Map<?, ?> given ? given : Map.of();
            if (body != null && headers.keySet().stream().noneMatch(name -> "content-type".equalsIgnoreCase(name + ""))) {
                request.header("Content-Type", body instanceof String ? "text/plain" : "application/json");
            }
            headers.forEach((name, value) -> request.setHeader(name.toString(), String.valueOf(value)));
            String method = payload.get("method") instanceof String given ? given.toUpperCase() : "GET";
            return request.method(method, body == null
                    ? BodyPublishers.noBody()
                    : BodyPublishers.ofString(body instanceof String text ? text : json.writeValueAsString(body))).build();
        } catch (IllegalArgumentException e) {
            throw new PermanentJobException("This request isn't valid: " + e.getMessage());
        }
    }

    /**
     * Without this, anyone with an account could use the worker to reach the
     * database, the cloud provider's internal pages or other private machines.
     */
    private void checkAddress(URI uri) throws IOException {
        if (settings.allowPrivate()) {
            return;
        }
        for (InetAddress address : InetAddress.getAllByName(uri.getHost())) {
            if (isPrivate(address)) {
                throw new PermanentJobException(uri.getHost() + " is a private address, which isn't allowed."
                        + " Set TRACKYARD_HTTP_ALLOW_PRIVATE=true to allow it");
            }
        }
    }

    static boolean isPrivate(InetAddress address) {
        byte[] bytes = address.getAddress();
        int first = bytes[0] & 0xff;
        int second = bytes[1] & 0xff;
        boolean special = bytes.length == 4
                ? first == 0 || first >= 240 || first == 100 && second >= 64 && second < 128 // shared by providers
                : (first & 0xfe) == 0xfc || first == 0 && second == 0x64; // private, and IPv4 inside IPv6
        return special || address.isLoopbackAddress() || address.isAnyLocalAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress();
    }

    /** JSON stays JSON, so later steps can use its fields. Anything else becomes text. */
    private Object parse(String body) {
        try {
            return json.readValue(body, Object.class);
        } catch (RuntimeException e) {
            return body;
        }
    }
}
