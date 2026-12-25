package dev.trackyard.live;

import dev.trackyard.job.JobNews;
import dev.trackyard.job.NewsListener;
import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter.SseEventBuilder;

/**
 * Tells open dashboards that something changed, using Server-Sent Events.
 *
 * <p>Workers are separate processes, so the news travels through PostgreSQL (see
 * {@link JobNews}). Only the dashboards of the team that changed hear about it,
 * and they simply load what they show again.
 */
@Component
public class ChangeFeed implements SmartLifecycle, NewsListener.Audience {

    /** Groups bursts of changes, so a busy queue doesn't flood the browsers. */
    private static final int PAUSE_MILLIS = 300;

    private final DataSource dataSource;
    /** Each open dashboard and the team it belongs to. */
    private final Map<SseEmitter, UUID> dashboards = new ConcurrentHashMap<>();
    private NewsListener listener;
    private volatile boolean open = true;

    public ChangeFeed(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    public SseEmitter subscribe(UUID teamId) {
        SseEmitter dashboard = new SseEmitter(0L); // no time limit
        dashboard.onCompletion(() -> dashboards.remove(dashboard));
        dashboard.onError(error -> dashboards.remove(dashboard));
        dashboards.put(dashboard, teamId);
        startListening();
        return dashboard;
    }

    /** Waits for the first dashboard, so workers never hold a connection for this. */
    private synchronized void startListening() {
        if (listener == null) {
            listener = new NewsListener(dataSource, JobNews.CHANGED, this);
        }
    }

    @Override
    public void connected() {
        sendChange(Set.copyOf(dashboards.values()));
    }

    @Override
    public void news(Set<String> teamIds) {
        sendChange(teamIds.stream().map(UUID::fromString).collect(Collectors.toSet()));
        try {
            Thread.sleep(PAUSE_MILLIS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Finds out which browser tabs were closed. */
    @Override
    public void quiet() {
        send(Set.copyOf(dashboards.values()), () -> SseEmitter.event().comment("ping"));
    }

    private void sendChange(Set<UUID> teams) {
        send(teams, () -> SseEmitter.event().name("change").data("1"));
    }

    private void send(Set<UUID> teams, Supplier<SseEventBuilder> event) {
        dashboards.forEach((dashboard, team) -> {
            if (!teams.contains(team)) {
                return;
            }
            try {
                dashboard.send(event.get());
            } catch (IOException | IllegalStateException e) {
                dashboards.remove(dashboard); // the browser tab was closed
            }
        });
    }

    @Override
    public void start() {
        // Nothing to do until the first dashboard connects
    }

    /** Closes the streams first. Otherwise the web server would wait for them before stopping. */
    @Override
    public synchronized void stop() {
        open = false;
        if (listener != null) {
            listener.close();
        }
        dashboards.keySet().forEach(SseEmitter::complete);
    }

    @Override
    public boolean isRunning() {
        return open;
    }
}
