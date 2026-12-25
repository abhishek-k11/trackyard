package dev.trackyard.account;

import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

/** Signing up, logging in, and finding out who a request comes from. */
@Repository
public class Accounts {

    public static final Duration SESSION_LENGTH = Duration.ofDays(30);

    private static final UUID FIRST_TEAM = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final int MIN_PASSWORD_LENGTH = 10;
    /** bcrypt ignores everything after this many bytes. */
    private static final int MAX_PASSWORD_BYTES = 72;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final PasswordEncoder passwords;
    /** Compared with when an email is unknown, so both cases take equally long. */
    private final String unusedHash;

    public Accounts(JdbcTemplate jdbc, TransactionTemplate transaction, PasswordEncoder passwords) {
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.passwords = passwords;
        this.unusedHash = passwords.encode(Secrets.create());
    }

    /** What the dashboard shows about the person who is logged in. */
    public record Profile(String email, String teamName, boolean owner, boolean demo) {
    }

    public record Guest(UUID userId, UUID teamId) {
    }

    /**
     * Creates an account. With an invite the person joins that team, otherwise
     * they get a new team of their own.
     *
     * @throws IllegalArgumentException with a message for the user if something is wrong
     * @throws org.springframework.dao.DuplicateKeyException if the email already has an account
     */
    public UUID signUp(String email, String password, String teamName, String invite) {
        String address = clean(email).toLowerCase(Locale.ROOT);
        String team = clean(teamName);
        require(address.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+") && address.length() <= 254,
                "Enter a valid email address");
        checkNewPassword(password);
        require(invite != null || (!team.isEmpty() && team.length() <= 100),
                "Enter a team name with up to 100 characters");
        String hash = passwords.encode(password);

        return transaction.execute(status -> {
            UUID teamId = invite != null ? useInvite(invite) : createTeam(team);
            return jdbc.queryForObject("""
                    INSERT INTO users (team_id, email, password_hash, is_owner) VALUES (?, ?, ?, ?)
                    RETURNING id
                    """, UUID.class, teamId, address, hash, invite == null);
        });
    }

    private static void checkNewPassword(String password) {
        require(password != null && password.length() >= MIN_PASSWORD_LENGTH,
                "Use a password with at least " + MIN_PASSWORD_LENGTH + " characters");
        require(password.getBytes(StandardCharsets.UTF_8).length <= MAX_PASSWORD_BYTES,
                "Use a password with at most " + MAX_PASSWORD_BYTES + " characters");
    }

    /**
     * Changes a password and ends every session but this one, so someone who
     * knew the old password is out.
     *
     * @throws IllegalArgumentException if the new password isn't good enough
     */
    public boolean changePassword(UUID userId, String current, String next, String sessionToken) {
        checkNewPassword(next);
        String email = profile(userId).email();
        if (checkPassword(email, current).isEmpty()) {
            return false;
        }
        String hash = passwords.encode(next);
        transaction.executeWithoutResult(status -> {
            jdbc.update("UPDATE users SET password_hash = ? WHERE id = ?", hash, userId);
            jdbc.update("DELETE FROM sessions WHERE user_id = ? AND token_hash <> ?",
                    userId, Secrets.hash(sessionToken));
        });
        return true;
    }

    /** Returns the secret for a link that lets this person choose a new password, or empty if nobody has this email. */
    public Optional<String> startReset(String email) {
        jdbc.update("DELETE FROM password_resets WHERE expires_at < now()");
        String token = Secrets.create();
        int added = jdbc.update("""
                INSERT INTO password_resets (token_hash, user_id, expires_at)
                SELECT ?, u.id, now() + interval '1 hour'
                FROM users u JOIN teams t ON t.id = u.team_id
                WHERE u.email = ? AND NOT t.is_demo
                """, Secrets.hash(token), clean(email).toLowerCase(Locale.ROOT));
        return added == 1 ? Optional.of(token) : Optional.empty();
    }

    /**
     * Sets a new password with the secret from an email. This also logs the
     * person out everywhere and ends their other reset links.
     *
     * @throws IllegalArgumentException if the link or the password isn't good
     */
    public void finishReset(String token, String next) {
        checkNewPassword(next);
        String hash = passwords.encode(next);
        transaction.executeWithoutResult(status -> {
            List<UUID> users = jdbc.queryForList(
                    "DELETE FROM password_resets WHERE token_hash = ? AND expires_at > now() RETURNING user_id",
                    UUID.class, Secrets.hash(clean(token)));
            require(!users.isEmpty(), "This link has expired or was already used. Ask for a new one.");
            jdbc.update("UPDATE users SET password_hash = ? WHERE id = ?", hash, users.getFirst());
            jdbc.update("DELETE FROM sessions WHERE user_id = ?", users.getFirst());
            jdbc.update("DELETE FROM password_resets WHERE user_id = ?", users.getFirst());
        });
    }

    /** Makes a demo team with one person, who can't log in again later. */
    public Guest createGuest() {
        return transaction.execute(status -> {
            UUID teamId = jdbc.queryForObject(
                    "INSERT INTO teams (name, is_demo) VALUES ('Demo team', true) RETURNING id", UUID.class);
            UUID userId = jdbc.queryForObject("""
                    INSERT INTO users (team_id, email, password_hash, is_owner) VALUES (?, ?, ?, true)
                    RETURNING id
                    """, UUID.class, teamId, "guest-" + teamId + "@demo.invalid", unusedHash);
            return new Guest(userId, teamId);
        });
    }

    /** Each invite works once. If signing up fails later, the transaction gives it back. */
    private UUID useInvite(String invite) {
        List<UUID> teams = jdbc.queryForList(
                "DELETE FROM invites WHERE token_hash = ? AND expires_at > now() RETURNING team_id",
                UUID.class, Secrets.hash(invite));
        require(!teams.isEmpty(), "This invite link has expired or was already used. Ask for a new one.");
        return teams.getFirst();
    }

    /** The first person ever takes over the first team, with all jobs from before accounts existed. */
    private UUID createTeam(String name) {
        // The lock makes two people who sign up at the same moment take turns
        jdbc.queryForObject("SELECT id FROM teams WHERE id = ? FOR NO KEY UPDATE", UUID.class, FIRST_TEAM);
        int taken = jdbc.update("""
                UPDATE teams SET name = ?
                WHERE id = ? AND NOT EXISTS (SELECT 1 FROM users WHERE team_id = teams.id)
                """, name, FIRST_TEAM);
        return taken == 1 ? FIRST_TEAM
                : jdbc.queryForObject("INSERT INTO teams (name) VALUES (?) RETURNING id", UUID.class, name);
    }

    /** Returns the user's id, or empty if the email or password is wrong. */
    public Optional<UUID> checkPassword(String email, String password) {
        record Login(UUID id, String hash) {
        }
        Optional<Login> login = jdbc.query("SELECT id, password_hash FROM users WHERE email = ?",
                (rs, row) -> new Login(rs.getObject("id", UUID.class), rs.getString("password_hash")),
                clean(email).toLowerCase(Locale.ROOT)).stream().findFirst();
        boolean matches = passwords.matches(password == null ? "" : password, login.map(Login::hash).orElse(unusedHash));
        return matches ? login.map(Login::id) : Optional.empty();
    }

    /** Returns the secret for the browser's cookie. */
    public String startSession(UUID userId) {
        jdbc.update("DELETE FROM sessions WHERE expires_at < now()");
        String token = Secrets.create();
        jdbc.update("""
                INSERT INTO sessions (token_hash, user_id, expires_at)
                VALUES (?, ?, now() + ? * interval '1 second')
                """, Secrets.hash(token), userId, SESSION_LENGTH.toSeconds());
        return token;
    }

    public void endSession(String token) {
        jdbc.update("DELETE FROM sessions WHERE token_hash = ?", Secrets.hash(token));
    }

    public Optional<Caller> findBySession(String token) {
        return jdbc.query("""
                SELECT u.id, u.team_id, u.is_owner, t.is_demo
                FROM sessions s JOIN users u ON u.id = s.user_id JOIN teams t ON t.id = u.team_id
                WHERE s.token_hash = ? AND s.expires_at > now()
                """, Accounts::toCaller, Secrets.hash(token)).stream().findFirst();
    }

    public Optional<Caller> findByApiKey(String key) {
        String hash = Secrets.hash(key);
        Optional<Caller> caller = jdbc.query("""
                SELECT k.team_id, t.is_demo
                FROM api_keys k JOIN teams t ON t.id = k.team_id
                WHERE k.key_hash = ?
                """, (rs, row) -> new Caller(rs.getObject("team_id", UUID.class), null, false, rs.getBoolean("is_demo")),
                hash)
                .stream().findFirst();
        if (caller.isPresent()) {
            // At most once a minute, so a busy app doesn't cause a write per request
            jdbc.update("""
                    UPDATE api_keys SET last_used_at = now()
                    WHERE key_hash = ? AND (last_used_at IS NULL OR last_used_at < now() - interval '1 minute')
                    """, hash);
        }
        return caller;
    }

    public Profile profile(UUID userId) {
        return jdbc.queryForObject("""
                SELECT u.email, t.name, u.is_owner, t.is_demo
                FROM users u JOIN teams t ON t.id = u.team_id
                WHERE u.id = ?
                """, (rs, row) -> new Profile(rs.getString("email"), rs.getString("name"),
                rs.getBoolean("is_owner"), rs.getBoolean("is_demo")),
                userId);
    }

    private static Caller toCaller(ResultSet rs, int row) throws SQLException {
        return new Caller(rs.getObject("team_id", UUID.class), rs.getObject("id", UUID.class),
                rs.getBoolean("is_owner"), rs.getBoolean("is_demo"));
    }

    private static String clean(String text) {
        return text == null ? "" : text.strip();
    }

    private static void require(boolean ok, String message) {
        if (!ok) {
            throw new IllegalArgumentException(message);
        }
    }
}
