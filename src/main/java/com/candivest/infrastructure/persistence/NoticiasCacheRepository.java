package com.candivest.infrastructure.persistence;

import com.candivest.domain.model.NoticiaItem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

@Repository
public class NoticiasCacheRepository {

    private static final Logger log = LoggerFactory.getLogger(NoticiasCacheRepository.class);

    private static final RowMapper<NoticiaItem> NOTICIA_ROW_MAPPER = (rs, i) -> new NoticiaItem(
            rs.getString("chave"),
            rs.getString("titulo"),
            rs.getString("fonte"),
            rs.getString("url"),
            rs.getString("resumo"),
            rs.getString("publicado_em"),
            rs.getString("coletado_em")
    );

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
                NOTICIA_ROW_MAPPER,
                chave
        );
    }

    public List<NoticiaItem> findAll() {
        return jdbc.query(
                """
                SELECT chave, titulo, fonte, url, resumo, publicado_em, coletado_em
                FROM noticias_cache
                ORDER BY publicado_em DESC, id ASC
                """,
                NOTICIA_ROW_MAPPER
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
        } catch (DateTimeParseException e) {
            log.warn("Timestamp invalido em noticias_cache para chave '{}': {}", chave, rows.get(0));
            return Optional.empty();
        }
    }

    @Transactional
    public void replaceForChaveAndPurgeOld(String chave, List<NoticiaItem> items, Instant retentionCutoff) {
        jdbc.update("DELETE FROM noticias_cache WHERE chave = ?", chave);
        insertBatch(chave, items);
        purgeOlderThan(retentionCutoff);
    }

    @Transactional
    public void saveWithoutDuplicateUrls(String chave, List<NoticiaItem> items, Instant retentionCutoff) {
        if (items != null && !items.isEmpty()) {
            Set<String> existingUrls = new HashSet<>(jdbc.query(
                    "SELECT url FROM noticias_cache",
                    (rs, i) -> rs.getString("url")
            ));
            List<NoticiaItem> freshItems = items.stream()
                    .filter(item -> item.url() != null && !item.url().isBlank())
                    .filter(item -> existingUrls.add(item.url().trim()))
                    .toList();
            insertBatch(chave, freshItems);
        }
        purgeOlderThan(retentionCutoff);
    }

    public int purgeOlderThan(Instant retentionCutoff) {
        return jdbc.update("DELETE FROM noticias_cache WHERE coletado_em < ?", retentionCutoff.toString());
    }

    private void insertBatch(String chave, List<NoticiaItem> items) {
        if (items == null || items.isEmpty()) {
            return;
        }
        List<Object[]> batchArgs = items.stream()
                .map(item -> new Object[]{
                        chave,
                        item.titulo(),
                        item.fonte() == null ? "" : item.fonte(),
                        item.url().trim(),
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
}
