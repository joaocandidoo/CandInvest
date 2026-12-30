package com.candivest.infrastructure.persistence;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

@Repository
public class AllocationTargetRepository {

    private final JdbcTemplate jdbc;

    public AllocationTargetRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Map<String, BigDecimal> findByUser(long userId) {
        Map<String, BigDecimal> map = new LinkedHashMap<>();
        jdbc.query(
                "SELECT classe, percentual_alvo FROM allocation_targets WHERE user_id = ? ORDER BY classe ASC",
                rs -> {
                    map.put(
                            rs.getString("classe"),
                            BigDecimal.valueOf(rs.getDouble("percentual_alvo")).setScale(2, RoundingMode.HALF_UP)
                    );
                },
                userId
        );
        return map;
    }

    @Transactional
    public void replaceAll(long userId, Map<String, BigDecimal> targets) {
        String nowIso = Instant.now().toString();
        jdbc.update("DELETE FROM allocation_targets WHERE user_id = ?", userId);
        String sql = "INSERT INTO allocation_targets (user_id, classe, percentual_alvo, updated_at) VALUES (?, ?, ?, ?)";
        for (Map.Entry<String, BigDecimal> e : targets.entrySet()) {
            jdbc.update(sql, userId, e.getKey(), e.getValue().setScale(2, RoundingMode.HALF_UP).doubleValue(), nowIso);
        }
    }
}
