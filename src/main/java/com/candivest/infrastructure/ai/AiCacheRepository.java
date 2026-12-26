package com.candivest.infrastructure.ai;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Optional;

// Cache local no SQLite (ai_cache) indexado por SHA-256 com TTL configuravel para economizar Free Tier e evitar HTTP 429.
@Repository
public class AiCacheRepository {

    private final JdbcTemplate jdbc;

    public AiCacheRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public static String sha256Key(String operation, String model, String payload) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            String composite = operation + "|" + model + "|" + (payload == null ? "" : payload);
            byte[] hash = digest.digest(composite.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (Exception e) {
            throw new IllegalStateException("Falha ao calcular hash de cache da IA.", e);
        }
    }

    public static String sha256Bytes(String operation, String model, byte[] bytes) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update((operation + "|" + model + "|").getBytes(StandardCharsets.UTF_8));
            if (bytes != null) {
                digest.update(bytes);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (Exception e) {
            throw new IllegalStateException("Falha ao calcular hash binario de cache da IA.", e);
        }
    }

    public Optional<String> findValid(String cacheKey, Instant now) {
        var rows = jdbc.query(
                "SELECT response_json, expires_at FROM ai_cache WHERE cache_key = ?",
                (rs, i) -> new CacheRow(rs.getString("response_json"), rs.getString("expires_at")),
                cacheKey
        );
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        CacheRow row = rows.get(0);
        if (Instant.parse(row.expiresAt()).isAfter(now)) {
            return Optional.of(row.responseJson());
        }
        return Optional.empty();
    }

    public void save(String cacheKey, String operation, String model, String responseJson, Instant now, Duration ttl) {
        Instant expiresAt = now.plus(ttl);
        jdbc.update(
                """
                INSERT INTO ai_cache (cache_key, operation, model, response_json, created_at, expires_at)
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT(cache_key) DO UPDATE SET
                    operation = excluded.operation,
                    model = excluded.model,
                    response_json = excluded.response_json,
                    created_at = excluded.created_at,
                    expires_at = excluded.expires_at
                """,
                cacheKey, operation, model, responseJson, now.toString(), expiresAt.toString()
        );
    }

    private record CacheRow(String responseJson, String expiresAt) {}
}
