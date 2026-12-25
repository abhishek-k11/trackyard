package dev.trackyard.job;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.postgresql.PGConnection;
import org.postgresql.PGNotification;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Listens to one channel of {@link JobNews}, and reconnects when the connection breaks. */
public class NewsListener implements AutoCloseable {

    /** All methods are called on the listener's own thread. */
    public interface Audience {

        /** Listening has (re)started. Anything may have changed before this. */
        void connected();

        void news(Set<String> messages);

        /** Nothing happened for 10 seconds. */
        default void quiet() {
        }
    }

    private static final Logger log = LoggerFactory.getLogger(NewsListener.class);
    private static final int QUIET_MILLIS = 10_000;

    private final DataSource dataSource;
    private final String channel;
    private final Audience audience;
    private volatile boolean open = true;

    /** Starts listening. This keeps one database connection for itself. */
    public NewsListener(DataSource dataSource, String channel, Audience audience) {
        this.dataSource = dataSource;
        this.channel = channel;
        this.audience = audience;
        Thread.ofPlatform().daemon().name(channel + "-listener").start(this::listen);
    }

    private void listen() {
        while (open) {
            try (Connection connection = dataSource.getConnection();
                    Statement statement = connection.createStatement()) {
                statement.execute("LISTEN " + channel);
                audience.connected();
                PGConnection postgres = connection.unwrap(PGConnection.class);
                while (open) {
                    PGNotification[] news = postgres.getNotifications(QUIET_MILLIS);
                    if (news == null || news.length == 0) {
                        audience.quiet();
                    } else {
                        audience.news(Stream.of(news).map(PGNotification::getParameter).collect(Collectors.toSet()));
                    }
                }
            } catch (SQLException e) {
                if (open) {
                    log.warn("Lost the connection for job news, trying again: {}", e.getMessage());
                    pause();
                }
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

    /** The thread ends by itself within 10 seconds, or when the database connection closes. */
    @Override
    public void close() {
        open = false;
    }
}
