package com.candivest;

import com.candivest.application.AiCopilotService;
import com.candivest.application.AuthService;
import com.candivest.application.NoticiasService;
import com.candivest.domain.model.AiChatRequest;
import com.candivest.domain.model.AiChatResponse;
import com.candivest.domain.model.NoticiaItem;
import com.candivest.domain.model.NoticiasResponse;
import com.candivest.infrastructure.persistence.DatabaseMigrationService;
import com.candivest.infrastructure.persistence.FundamentalRepository;
import com.candivest.infrastructure.persistence.MarketCatalogRepository;
import com.candivest.infrastructure.persistence.NoticiasCacheRepository;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:sqlite:file:candivest_noticias_test?mode=memory&cache=shared",
        "candivest.market.enabled=false",
        "candivest.ai.api-key=",
        "candivest.ai.local-config-file="
})
class NoticiasServiceAndApiTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private NoticiasCacheRepository cacheRepository;

    @Autowired
    private MarketCatalogRepository catalogRepository;

    @Autowired
    private FundamentalRepository fundamentalRepository;

    @Autowired
    private AiCopilotService aiCopilotService;

    @BeforeEach
    void limparNoticiasCache() {
        jdbcTemplate.update("DELETE FROM noticias_cache");
    }

    private Cookie loginDemoUser() throws Exception {
        String payload = String.format(
                "{\"login\":\"%s\",\"password\":\"%s\"}",
                DatabaseMigrationService.DEFAULT_DEMO_LOGIN,
                DatabaseMigrationService.DEFAULT_DEMO_PASS
        );
        MvcResult res = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andReturn();
        return res.getResponse().getCookie(AuthService.SESSION_COOKIE_NAME);
    }

    @Test
    void deveCriarTabelaEIndiceNoticiasCacheEExporEndpointsRestComFallbackSeguro() throws Exception {
        Integer idxCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sqlite_master WHERE type='index' AND name='idx_noticias_cache_chave_coletado'",
                Integer.class
        );
        assertThat(idxCount).isEqualTo(1);

        // Sem autenticacao retorna 401
        mockMvc.perform(get("/api/noticias/mercado"))
                .andExpect(status().isUnauthorized());

        Cookie session = loginDemoUser();

        // Com market.enabled=false e cache vazio, devolve 200 OK com lista vazia sem quebrar
        mockMvc.perform(get("/api/noticias/mercado").cookie(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.chave").value("MERCADO_GERAL"))
                .andExpect(jsonPath("$.noticias").isArray());

        mockMvc.perform(get("/api/ativos/PETR4/noticias").cookie(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.chave").value("PETR4"))
                .andExpect(jsonPath("$.noticias").isArray());
    }

    @Test
    void deveRespeitarTtlCacheSubstituicaoLimpeza7DiasFiltroAtivoXxeEFallback() {
        Instant t0 = Instant.parse("2026-12-31T15:00:00Z");

        // Insere registro antigo (> 7 dias) para validar limpeza automatica
        jdbcTemplate.update(
                """
                INSERT INTO noticias_cache (chave, titulo, fonte, url, resumo, publicado_em, coletado_em)
                VALUES ('ANTIGA_KEY', 'Noticia muito antiga', 'Fonte', 'https://exemplo.com/old', '', ?, ?)
                """,
                t0.minusSeconds(10 * 86400L).toString(),
                t0.minusSeconds(9 * 86400L).toString()
        );

        String mercadoXml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <rss version="2.0"><channel>
                  <item>
                    <title>Ibovespa sobe com expectativas para Selic - Valor Economico</title>
                    <link>https://news.google.com/articles/1</link>
                    <pubDate>Thu, 31 Dec 2026 14:30:00 GMT</pubDate>
                    <source>Valor Economico</source>
                    <description>Mercado financeiro reage a dados macroeconomicos no Brasil.</description>
                  </item>
                  <item>
                    <title>Ibovespa sobe com expectativas para Selic - Valor Economico</title>
                    <link>https://news.google.com/articles/1-dup</link>
                    <pubDate>Thu, 31 Dec 2026 14:25:00 GMT</pubDate>
                    <source>Valor Economico</source>
                  </item>
                  <item>
                    <title>Wall Street opera em alta no ultimo pregao do ano - InfoMoney</title>
                    <link>https://news.google.com/articles/2</link>
                    <pubDate>Thu, 31 Dec 2026 13:00:00 GMT</pubDate>
                    <source>InfoMoney</source>
                  </item>
                </channel></rss>
                """;

        AtomicInteger fetchCalls = new AtomicInteger(0);
        NoticiasService serviceT0 = new NoticiasService(
                cacheRepository, catalogRepository, fundamentalRepository, true,
                Clock.fixed(t0, ZoneOffset.UTC),
                url -> {
                    fetchCalls.incrementAndGet();
                    return Optional.of(mercadoXml);
                }
        );

        // 1. Primeira busca popula SQLite, deduplica e purga > 7 dias
        NoticiasResponse r1 = serviceT0.obterNoticiasMercado(false);
        assertThat(r1.doCache()).isFalse();
        assertThat(r1.noticias()).hasSize(2);
        assertThat(r1.noticias().get(0).fonte()).isEqualTo("Valor Economico");
        assertThat(fetchCalls.get()).isEqualTo(1);

        Integer oldRemaining = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM noticias_cache WHERE chave = 'ANTIGA_KEY'", Integer.class
        );
        assertThat(oldRemaining).isZero();

        // 2. Dentro do TTL de 45 min retorna do cache sem chamar RSS
        NoticiasService serviceWithinTtl = new NoticiasService(
                cacheRepository, catalogRepository, fundamentalRepository, true,
                Clock.fixed(t0.plusSeconds(30 * 60), ZoneOffset.UTC),
                url -> {
                    fetchCalls.incrementAndGet();
                    return Optional.of(mercadoXml);
                }
        );
        NoticiasResponse r2 = serviceWithinTtl.obterNoticiasMercado(false);
        assertThat(r2.doCache()).isTrue();
        assertThat(r2.noticias()).hasSize(2);
        assertThat(fetchCalls.get()).isEqualTo(1);

        // 3. Em falha de RSS apos TTL vencido, devolve o ultimo cache SQLite
        NoticiasService serviceFailAfterTtl = new NoticiasService(
                cacheRepository, catalogRepository, fundamentalRepository, true,
                Clock.fixed(t0.plusSeconds(60 * 60), ZoneOffset.UTC),
                url -> Optional.empty()
        );
        NoticiasResponse rFallback = serviceFailAfterTtl.obterNoticiasMercado(false);
        assertThat(rFallback.doCache()).isTrue();
        assertThat(rFallback.noticias()).hasSize(2);

        // 4. Protecao XXE rejeita DOCTYPE sem lancar excecao
        String xxeXml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE foo [ <!ENTITY xxe SYSTEM "file:///etc/passwd"> ]>
                <rss version="2.0"><channel><item><title>&xxe;</title><link>https://x.com</link></item></channel></rss>
                """;
        List<NoticiaItem> xxeParsed = serviceT0.parseRssXml(xxeXml, "TEST", t0);
        assertThat(xxeParsed).isEmpty();

        // 5. Noticias de ativo especifico filtram apenas resultados relevantes para o ativo
        String petrXml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <rss version="2.0"><channel>
                  <item>
                    <title>Petrobras (PETR4) anuncia dividendos extraordinarios - InfoMoney</title>
                    <link>https://news.google.com/articles/petr1</link>
                    <pubDate>Thu, 31 Dec 2026 14:00:00 GMT</pubDate>
                    <source>InfoMoney</source>
                  </item>
                  <item>
                    <title>Receita de bolo de cenoura faz sucesso nas redes - Portal Culinaria</title>
                    <link>https://news.google.com/articles/noise</link>
                    <pubDate>Thu, 31 Dec 2026 14:10:00 GMT</pubDate>
                    <source>Portal Culinaria</source>
                  </item>
                </channel></rss>
                """;
        NoticiasService assetService = new NoticiasService(
                cacheRepository, catalogRepository, fundamentalRepository, true,
                Clock.fixed(t0, ZoneOffset.UTC),
                url -> Optional.of(petrXml)
        );
        NoticiasResponse petrResp = assetService.obterNoticiasAtivo("petr4", false);
        assertThat(petrResp.chave()).isEqualTo("PETR4");
        assertThat(petrResp.noticias()).hasSize(1);
        assertThat(petrResp.noticias().get(0).titulo()).contains("Petrobras");
    }

    @Test
    void deveFiltrarPorDataPeriodoEscopoTermoLivreEBuscarRssSobDemandaSemDuplicarUrls() throws Exception {
        jdbcTemplate.update("DELETE FROM noticias_cache");
        Instant now = Instant.parse("2026-12-31T15:00:00Z");

        // Popula cache com datas distintas (HOJE, 5 dias, 20 dias) e escopos (B3, GLOBAL, MACRO)
        cacheRepository.saveWithoutDuplicateUrls("PETR4", List.of(
                new NoticiaItem("PETR4", "Petrobras aprova dividendo recorde na B3", "InfoMoney",
                        "https://exemplo.com/petr-hoje", "Dividendos PETR4", "2026-12-31T12:00:00Z", now.toString())
        ), now.minus(NoticiasService.RETENTION_DAYS));
        cacheRepository.saveWithoutDuplicateUrls("NVDA", List.of(
                new NoticiaItem("NVDA", "Nvidia dispara em Wall Street com chips de IA", "Bloomberg",
                        "https://exemplo.com/nvda-5d", "Mercado global EUA", "2026-12-26T10:00:00Z", now.toString())
        ), now.minus(NoticiasService.RETENTION_DAYS));
        cacheRepository.saveWithoutDuplicateUrls(NoticiasService.CHAVE_MACRO, List.of(
                new NoticiaItem(NoticiasService.CHAVE_MACRO, "Copom mantem Selic e sinaliza cautela fiscal", "Valor Economico",
                        "https://exemplo.com/selic-20d", "Juros e inflacao", "2026-12-11T09:00:00Z", now.toString())
        ), now.minus(NoticiasService.RETENTION_DAYS));

        String petroleoXml = """
                <?xml version="1.0" encoding="UTF-8"?>
                <rss version="2.0"><channel>
                  <item>
                    <title>Petroleo Brent avanca 3% apos decisao da OPEP - Reuters</title>
                    <link>https://exemplo.com/petroleo-rss-1</link>
                    <pubDate>Thu, 31 Dec 2026 14:00:00 GMT</pubDate>
                    <source>Reuters</source>
                  </item>
                  <item>
                    <title>Petroleo Brent avanca 3% apos decisao da OPEP - Reuters</title>
                    <link>https://exemplo.com/petroleo-rss-1</link>
                    <pubDate>Thu, 31 Dec 2026 13:55:00 GMT</pubDate>
                    <source>Reuters</source>
                  </item>
                </channel></rss>
                """;

        AtomicInteger rssCalls = new AtomicInteger(0);
        NoticiasService service = new NoticiasService(
                cacheRepository, catalogRepository, fundamentalRepository, true,
                Clock.fixed(now, ZoneOffset.UTC),
                url -> {
                    rssCalls.incrementAndGet();
                    if (url.toLowerCase().contains("petroleo")) {
                        return Optional.of(petroleoXml);
                    }
                    return Optional.empty();
                },
                () -> Set.of("PETR4", "MXRF11")
        );

        // Filtro por periodo HOJE
        NoticiasResponse hoje = service.buscarNoticias(NoticiasService.NewsFilter.of(null, null, "TODOS", "HOJE", null, false, 10));
        assertThat(hoje.noticias()).extracting(NoticiaItem::titulo)
                .anyMatch(t -> t.contains("Petrobras"))
                .noneMatch(t -> t.contains("Copom"));

        // Filtro por periodo 7D vs 30D
        NoticiasResponse d7 = service.buscarNoticias(NoticiasService.NewsFilter.of(null, null, "TODOS", "7D", null, false, 10));
        assertThat(d7.noticias()).extracting(NoticiaItem::titulo)
                .anyMatch(t -> t.contains("Nvidia"))
                .noneMatch(t -> t.contains("Copom"));

        NoticiasResponse d30 = service.buscarNoticias(NoticiasService.NewsFilter.of(null, null, "MACRO", "30D", null, false, 10));
        assertThat(d30.noticias()).extracting(NoticiaItem::titulo)
                .anyMatch(t -> t.contains("Copom"));

        // Filtro por data exata YYYY-MM-DD
        NoticiasResponse exactDate = service.buscarNoticias(NoticiasService.NewsFilter.of(null, null, "TODOS", "TODOS", "2026-12-26", false, 10));
        assertThat(exactDate.noticias()).hasSize(1);
        assertThat(exactDate.noticias().get(0).titulo()).contains("Nvidia");

        // Filtro por escopo CARTEIRA (apenas ativos do usuario)
        NoticiasResponse carteira = service.buscarNoticias(NoticiasService.NewsFilter.of(null, null, "CARTEIRA", "TODOS", null, false, 10));
        assertThat(carteira.noticias()).extracting(NoticiaItem::chave).containsOnly("PETR4");

        // Busca sob demanda via RSS para termo livre sem duplicar URL no SQLite
        int callsBefore = rssCalls.get();
        NoticiasResponse petroleo = service.buscarNoticias(NoticiasService.NewsFilter.of("petroleo", null, "TODOS", "HOJE", null, false, 10));
        assertThat(rssCalls.get()).isGreaterThan(callsBefore);
        assertThat(petroleo.noticias()).hasSize(1);
        assertThat(petroleo.noticias().get(0).fonte()).isEqualTo("Reuters");

        // Repete com forceRefresh=true e confirma zero duplicacao de URL no SQLite
        service.buscarNoticias(NoticiasService.NewsFilter.of("petroleo", null, "TODOS", "HOJE", null, true, 10));
        Integer urlCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM noticias_cache WHERE url = 'https://exemplo.com/petroleo-rss-1'",
                Integer.class
        );
        assertThat(urlCount).isEqualTo(1);

        // Valida endpoint REST /api/news com filtros combinaveis
        Cookie session = loginDemoUser();
        mockMvc.perform(get("/api/news")
                        .param("date", "2026-12-26")
                        .param("scope", "GLOBAL")
                        .cookie(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.noticias[0].titulo").value("Nvidia dispara em Wall Street com chips de IA"));
    }

    @Test
    void deveIntegrarZeIaComFerramentaDeNoticiasCitandoTituloFonteDataETransparenciaQuandoVazio() {
        jdbcTemplate.update("DELETE FROM noticias_cache");
        Instant now = Instant.now();
        cacheRepository.saveWithoutDuplicateUrls("PETR4", List.of(
                new NoticiaItem(
                        "PETR4",
                        "Petrobras (PETR4) confirma pagamento de dividendos bilionarios",
                        "Valor Economico",
                        "https://exemplo.com/petr4-ze-ia",
                        "Fato relevante sobre proventos.",
                        "2026-12-31T14:30:00Z",
                        now.toString()
                )
        ), now.minus(NoticiasService.RETENTION_DAYS));

        // 1. Pergunta de noticias sobre PETR4 aciona get_market_news e cita titulo, fonte e data
        AiChatResponse resp = aiCopilotService.chat(
                new AiChatRequest("Quais as noticias sobre PETR4 em 2026-12-31?", "PETR4", null, "sess-news-1")
        );
        assertThat(resp.toolsUsed()).contains("get_market_news");
        assertThat(resp.answer())
                .contains("Petrobras (PETR4) confirma pagamento de dividendos bilionarios")
                .contains("Valor Economico")
                .contains("31/12/2026");

        // 2. Quando nao ha noticia no filtro pedido, avisa com transparencia e oferece ampliar periodo/RSS
        AiChatResponse emptyResp = aiCopilotService.chat(
                new AiChatRequest("Quais as noticias sobre PETR4 em 2025-01-01?", "PETR4", null, "sess-news-2")
        );
        assertThat(emptyResp.toolsUsed()).contains("get_market_news");
        assertThat(emptyResp.answer())
                .containsIgnoringCase("Nao encontrei noticias")
                .containsIgnoringCase("ampliar o periodo")
                .containsIgnoringCase("RSS");
    }
}
