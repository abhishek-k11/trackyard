package dev.trackyard.account;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** The people and API keys of a team. */
@Repository
public class Teams {

    private static final String KEY_START = "ty_";

    private final JdbcTemplate jdbc;

    public Teams(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record Member(UUID id, String email, boolean owner, Instant joinedAt) {
    }

    public record ApiKey(UUID id, String name, String hint, Instant createdAt, Instant lastUsedAt) {
    }

    /** {@code secret} is shown once, right after the key is made. It can't be read again. */
    public record NewApiKey(ApiKey key, String secret) {
    }

    public List<Member> members(UUID teamId) {
        return jdbc.query("SELECT * FROM users WHERE team_id = ? ORDER BY created_at",
                (rs, row) -> new Member(rs.getObject("id", UUID.class), rs.getString("email"),
                        rs.getBoolean("is_owner"), instant(rs, "created_at")), teamId);
    }

    /** Deletes a member's account, which also logs them out. Owners can't be removed. */
    public boolean removeMember(UUID teamId, UUID userId) {
        return jdbc.update("DELETE FROM users WHERE id = ? AND team_id = ? AND NOT is_owner", userId, teamId) == 1;
    }

    /** Returns the secret part of an invite link. It works once, for 7 days. */
    public String invite(UUID teamId) {
        jdbc.update("DELETE FROM invites WHERE expires_at < now()");
        String token = Secrets.create();
        jdbc.update("INSERT INTO invites (token_hash, team_id, expires_at) VALUES (?, ?, now() + interval '7 days')",
                Secrets.hash(token), teamId);
        return token;
    }

    /** The name of the team that an invite is for, or empty if it no longer works. */
    public Optional<String> invitedTo(String token) {
        return jdbc.queryForList("""
                SELECT t.name FROM invites i JOIN teams t ON t.id = i.team_id
                WHERE i.token_hash = ? AND i.expires_at > now()
                """, String.class, Secrets.hash(token)).stream().findFirst();
    }

    public List<ApiKey> apiKeys(UUID teamId) {
        return jdbc.query("SELECT * FROM api_keys WHERE team_id = ? ORDER BY created_at DESC", Teams::toKey, teamId);
    }

    public NewApiKey createApiKey(UUID teamId, String name) {
        String secret = KEY_START + Secrets.create();
        String hint = secret.substring(0, KEY_START.length() + 5);
        ApiKey key = jdbc.queryForObject(
                "INSERT INTO api_keys (team_id, name, key_hash, hint) VALUES (?, ?, ?, ?) RETURNING *",
                Teams::toKey, teamId, name, Secrets.hash(secret), hint);
        return new NewApiKey(key, secret);
    }

    /** The key stops working at once. */
    public boolean deleteApiKey(UUID teamId, UUID keyId) {
        return jdbc.update("DELETE FROM api_keys WHERE id = ? AND team_id = ?", keyId, teamId) == 1;
    }

    private static ApiKey toKey(ResultSet rs, int row) throws SQLException {
        return new ApiKey(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("hint"),
                instant(rs, "created_at"), instant(rs, "last_used_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
