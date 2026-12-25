package dev.trackyard.live;

import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import javax.sql.DataSource;
import org.postgresql.PGConnection;
import org.postgresql.PGNotification;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter.SseEventBuilder;

/**
 * Tells open dashboards that something changed, using Server-Sent Events.
 *
 * <p>Workers are separate processes, so the news travels through PostgreSQL: a
 * trigger sends NOTIFY, and this class listens for it. The message carries no
 * data. Dashboards simply load what they show again.
 */
@Component
public class ChangeFeed implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(ChangeFeed.class);
    private static final int PING_MILLIS = 10_000;
    /** Groups bursts of changes, so a busy queue doesn't flood the browsers. */
    private static final int PAUSE_MILLIS = 300;

    private final DataSource dataSource;
    private final Set<SseEmitter> dashboards = ConcurrentHashMap.newKeySet();
    private volatile boolean open = true;
    private Thread listener;

    public ChangeFeed(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    public SseEmitter subscribe() {
        SseEmitter dashboard = new SseEmitter(0L); // no time limit
        dashboard.onCompletion(() -> dashboards.remove(dashboard));
        dashboard.onError(error -> dashboards.remove(dashboard));
        dashboards.add(dashboard);
        startListening();
        return dashboard;
    }

    /** Waits for the first dashboard, so workers never hold a connection for this. */
    private synchronized void startListening() {
        if (listener == null) {
            listener = Thread.ofPlatform().daemon().name("change-feed").start(this::listen);
        }
    }

    private void listen() {
        while (open) {
            try (Connection connection = dataSource.getConnection();
                    Statement statement = connection.createStatement()) {
                statement.execute("LISTEN jobs_changed");
                sendChange(); // something may have changed while nobody was listening
                PGConnection postgres = connection.unwrap(PGConnection.class);
                while (open) {
                    PGNotification[] news = postgres.getNotifications(PING_MILLIS);
                    if (news == null || news.length == 0) {
                        send(SseEmitter.event().comment("ping")); // finds closed dashboards
                    } else {
                        sendChange();
                        Thread.sleep(PAUSE_MILLIS);
                    }
                }
            } catch (SQLException e) {
                if (open) {
                    log.warn("Lost the connection for live updates, trying again: {}", e.getMessage());
                    pause();
                }
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private void sendChange() {
        send(SseEmitter.event().name("change").data("1"));
    }

    private void send(SseEventBuilder event) {
        for (SseEmitter dashboard : dashboards) {
            try {
                dashboard.send(event);
            } catch (IOException | IllegalStateException e) {
                dashboards.remove(dashboard); // the browser tab was closed
            }
        }
    }

    private static void pause() {
        try {
            Thread.sleep(1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void start() {
        // Nothing to do until the first dashboard connects
    }

    /** Closes the streams first. Otherwise the web server would wait for them before stopping. */
    @Override
    public void stop() {
        open = false;
        dashboards.forEach(SseEmitter::complete);
    }

    @Override
    public boolean isRunning() {
        return open;
    }
}
