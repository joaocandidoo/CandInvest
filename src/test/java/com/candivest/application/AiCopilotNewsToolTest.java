package com.candivest.application;

import com.candivest.domain.model.NoticiaItem;
import com.candivest.infrastructure.persistence.NoticiasCacheRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:sqlite:file:candivest_ai_news_tool_test?mode=memory&cache=shared",
        "candivest.market.enabled=false",
        "candivest.ai.api-key=",
        "candivest.ai.local-config-file="
})
class AiCopilotNewsToolTest {

    @Autowired
    private AiCopilotService aiCopilotService;

    @Autowired
    private NoticiasCacheRepository cacheRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeEach
    void limparCache() {
        jdbcTemplate.update("DELETE FROM noticias_cache");
    }

    @Test
    void deveExecutarFerramentaGetMarketNewsComFiltrosDeTickerEDataERetornarOrientacaoQuandoVazio() throws Exception {
        Instant now = Instant.now();
        cacheRepository.saveWithoutDuplicateUrls("MXRF11", List.of(
                new NoticiaItem(
                        "MXRF11",
                        "MXRF11 divulga rendimento mensal e atualiza carteira de CRIs",
                        "Clube FII",
                        "https://exemplo.com/mxrf11-news",
                        "Relatorio gerencial aponta carteira adimplente.",
                        "2026-12-30T11:00:00Z",
                        now.toString()
                )
        ), now.minus(NoticiasService.RETENTION_DAYS));

        JsonNode argsEncontrado = objectMapper.readTree("""
                {"ticker":"MXRF11","date":"2026-12-30","limit":5}
                """);
        JsonNode resultOk = objectMapper.readTree(aiCopilotService.executeJavaTool("get_market_news", argsEncontrado));
        assertThat(resultOk.path("total").asInt()).isEqualTo(1);
        assertThat(resultOk.path("noticias").get(0).path("titulo").asText()).contains("MXRF11");
        assertThat(resultOk.path("noticias").get(0).path("fonte").asText()).isEqualTo("Clube FII");
        assertThat(resultOk.path("noticias").get(0).path("data").asText()).contains("30/12/2026");

        JsonNode argsVazio = objectMapper.readTree("""
                {"ticker":"MXRF11","date":"2025-01-01"}
                """);
        JsonNode resultEmpty = objectMapper.readTree(aiCopilotService.executeJavaTool("get_market_news", argsVazio));
        assertThat(resultEmpty.path("total").asInt()).isZero();
        assertThat(resultEmpty.path("orientacao").asText()).contains("RSS");
    }
}
