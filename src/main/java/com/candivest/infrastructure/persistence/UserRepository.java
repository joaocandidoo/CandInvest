package com.candivest.infrastructure.persistence;

import com.candivest.domain.model.AuthUser;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public class UserRepository {

    private final JdbcTemplate jdbc;

    public UserRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public record StoredUser(
            long id,
            String name,
            String login,
            String passwordHash,
            String createdAt
    ) {
        public AuthUser toPublicUser() {
            return new AuthUser(id, name, login, createdAt);
        }
    }

    public int count() {
        Integer total = jdbc.queryForObject("SELECT COUNT(*) FROM users", Integer.class);
        return total == null ? 0 : total;
    }

    public Optional<StoredUser> findByLogin(String login) {
        if (login == null || login.isBlank()) {
            return Optional.empty();
        }
        List<StoredUser> rows = jdbc.query(
                "SELECT id, name, login, password_hash, created_at FROM users WHERE LOWER(login) = LOWER(?)",
                (rs, i) -> new StoredUser(
                        rs.getLong("id"),
                        rs.getString("name"),
                        rs.getString("login"),
                        rs.getString("password_hash"),
                        rs.getString("created_at")
                ),
                login.trim()
        );
        return rows.stream().findFirst();
    }

    public Optional<AuthUser> findById(long id) {
        List<AuthUser> rows = jdbc.query(
                "SELECT id, name, login, created_at FROM users WHERE id = ?",
                (rs, i) -> new AuthUser(
                        rs.getLong("id"),
                        rs.getString("name"),
                        rs.getString("login"),
                        rs.getString("created_at")
                ),
                id
        );
        return rows.stream().findFirst();
    }

    public Optional<AuthUser> findPrimaryUser(String preferredLogin) {
        if (preferredLogin != null && !preferredLogin.isBlank()) {
            Optional<AuthUser> preferred = findByLogin(preferredLogin).map(StoredUser::toPublicUser);
            if (preferred.isPresent()) {
                return preferred;
            }
        }
        List<AuthUser> rows = jdbc.query(
                """
                SELECT u.id, u.name, u.login, u.created_at
                FROM users u
                ORDER BY
                    CASE WHEN LOWER(u.login) = LOWER(?) THEN 1 ELSE 0 END ASC,
                    (SELECT COUNT(*) FROM trades t WHERE t.user_id = u.id) DESC,
                    u.id ASC
                LIMIT 1
                """,
                (rs, i) -> new AuthUser(
                        rs.getLong("id"),
                        rs.getString("name"),
                        rs.getString("login"),
                        rs.getString("created_at")
                ),
                DatabaseMigrationService.DEFAULT_DEMO_LOGIN
        );
        return rows.stream().findFirst();
    }

    public AuthUser create(String name, String login, String passwordHash) {
        String createdAt = Instant.now().toString();
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            PreparedStatement ps = connection.prepareStatement(
                    "INSERT INTO users (name, login, password_hash, created_at) VALUES (?, ?, ?, ?)",
                    Statement.RETURN_GENERATED_KEYS
            );
            ps.setString(1, name.trim());
            ps.setString(2, login.trim().toLowerCase());
            ps.setString(3, passwordHash);
            ps.setString(4, createdAt);
            return ps;
        }, keyHolder);

        Number key = keyHolder.getKey();
        long id = key != null
                ? key.longValue()
                : findByLogin(login).map(StoredUser::id).orElseThrow();
        return new AuthUser(id, name.trim(), login.trim().toLowerCase(), createdAt);
    }

    public void saveSession(String tokenHash, long userId, Instant createdAt, Instant expiresAt) {
        jdbc.update(
                "INSERT INTO user_sessions (token_hash, user_id, created_at, expires_at) VALUES (?, ?, ?, ?)",
                tokenHash, userId, createdAt.toString(), expiresAt.toString()
        );
    }

    public Optional<AuthUser> findUserByValidSession(String tokenHash, Instant now) {
        List<AuthUser> rows = jdbc.query(
                """
                SELECT u.id, u.name, u.login, u.created_at
                FROM user_sessions s
                JOIN users u ON u.id = s.user_id
                WHERE s.token_hash = ? AND s.expires_at > ?
                """,
                (rs, i) -> new AuthUser(
                        rs.getLong("id"),
                        rs.getString("name"),
                        rs.getString("login"),
                        rs.getString("created_at")
                ),
                tokenHash, now.toString()
        );
        return rows.stream().findFirst();
    }

    public void deleteSession(String tokenHash) {
        jdbc.update("DELETE FROM user_sessions WHERE token_hash = ?", tokenHash);
    }

    public void deleteExpiredSessions(Instant now) {
        jdbc.update("DELETE FROM user_sessions WHERE expires_at <= ?", now.toString());
    }
}
