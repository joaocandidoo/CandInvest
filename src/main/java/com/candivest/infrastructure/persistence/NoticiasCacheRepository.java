package com.candivest.infrastructure.persistence;

import com.candivest.domain.model.NoticiaItem;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public class NoticiasCacheRepository {

    private final JdbcTemplate jdbc;

    public NoticiasCacheRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<NoticiaItem> findByChave(String chave) {
        return jdbc.query(
                """
                SELECT chave, titulo, fonte, url, resumo, publicado_em, coletado_em
                FROM noticias_cache
                WHERE chave = ?
                ORDER BY publicado_em DESC, id ASC
                """,
                (rs, i) -> new NoticiaItem(
                        rs.getString("chave"),
                        rs.getString("titulo"),
                        rs.getString("fonte"),
                        rs.getString("url"),
                        rs.getString("resumo"),
                        rs.getString("publicado_em"),
                        rs.getString("coletado_em")
                ),
                chave
        );
    }

    public Optional<Instant> findLatestColetadoEm(String chave) {
        List<String> rows = jdbc.query(
                "SELECT MAX(coletado_em) AS ultimo FROM noticias_cache WHERE chave = ?",
                (rs, i) -> rs.getString("ultimo"),
                chave
        );
        if (rows.isEmpty() || rows.get(0) == null || rows.get(0).isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(Instant.parse(rows.get(0)));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    @Transactional
    public void replaceForChaveAndPurgeOld(String chave, List<NoticiaItem> items, Instant retentionCutoff) {
        jdbc.update("DELETE FROM noticias_cache WHERE chave = ?", chave);
        if (items != null && !items.isEmpty()) {
            List<Object[]> batchArgs = items.stream()
                    .map(item -> new Object[]{
                            chave,
                            item.titulo(),
                            item.fonte() == null ? "" : item.fonte(),
                            item.url(),
                            item.resumo() == null ? "" : item.resumo(),
                            item.publicadoEm(),
                            item.coletadoEm()
                    })
                    .toList();
            jdbc.batchUpdate(
                    """
                    INSERT INTO noticias_cache (chave, titulo, fonte, url, resumo, publicado_em, coletado_em)
                    VALUES (?, ?, ?, ?, ?, ?, ?)
                    """,
                    batchArgs
            );
        }
        purgeOlderThan(retentionCutoff);
    }

    public int purgeOlderThan(Instant retentionCutoff) {
        return jdbc.update("DELETE FROM noticias_cache WHERE coletado_em < ?", retentionCutoff.toString());
    }
}
