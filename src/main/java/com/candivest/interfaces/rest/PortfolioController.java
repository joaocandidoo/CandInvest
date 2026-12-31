package com.candivest.interfaces.rest;

import com.candivest.application.AiCopilotService;
import com.candivest.application.MarketCatalogService;
import com.candivest.application.OpportunityScannerService;
import com.candivest.application.PortfolioService;
import com.candivest.domain.model.AiChatRequest;
import com.candivest.domain.model.AiChatResponse;
import com.candivest.domain.model.AiExplainResponse;
import com.candivest.domain.model.OpportunitiesNowResponse;
import com.candivest.domain.model.PortfolioSummary;
import com.candivest.infrastructure.csv.B3CsvImporter;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class PortfolioController {

    private final PortfolioService portfolioService;
    private final OpportunityScannerService opportunityScannerService;
    private final MarketCatalogService marketCatalogService;
    private final AiCopilotService aiCopilotService;

    public PortfolioController(
            PortfolioService portfolioService,
            OpportunityScannerService opportunityScannerService,
            MarketCatalogService marketCatalogService,
            AiCopilotService aiCopilotService
    ) {
        this.portfolioService = portfolioService;
        this.opportunityScannerService = opportunityScannerService;
        this.marketCatalogService = marketCatalogService;
        this.aiCopilotService = aiCopilotService;
    }

    public record AiConfigUpdateRequest(String apiKey, String model, boolean clearKey) {}

    @GetMapping("/portfolio")
    public ResponseEntity<?> getPortfolio(
            @RequestParam(required = false) BigDecimal aporte,
            @RequestParam(required = false, defaultValue = "BRL") String moeda
    ) {
        try {
            return ResponseEntity.ok(portfolioService.getConsolidatedPortfolio(aporte, moeda));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("status", "ERRO", "message", e.getMessage()));
        }
    }

    @GetMapping("/aporte/sugestao")
    public ResponseEntity<?> sugerirAporte(
            @RequestParam BigDecimal valor,
            @RequestParam(required = false) List<String> tiposAtivo,
            @RequestParam(required = false) String subClasse,
            @RequestParam(required = false) Integer qtdOpcoes,
            @RequestParam(required = false) String ordenarPor,
            @RequestParam(required = false, defaultValue = "true") boolean apenasComprar,
            @RequestParam(required = false, defaultValue = "true") boolean incluirForaDaCarteira,
            @RequestParam(required = false, defaultValue = "TESE_AUTO") String modoAlocacao,
            @RequestParam(required = false, defaultValue = "BRL") String moeda
    ) {
        try {
            return ResponseEntity.ok(opportunityScannerService.sugerirAporte(
                    valor, tiposAtivo, qtdOpcoes, ordenarPor, apenasComprar, incluirForaDaCarteira, modoAlocacao, moeda, subClasse));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("status", "ERRO", "message", e.getMessage()));
        }
    }

    @GetMapping("/opportunities/now")
    public OpportunitiesNowResponse getOpportunitiesNow() {
        return opportunityScannerService.scanNow();
    }

    @GetMapping("/oportunidades")
    public ResponseEntity<?> getOportunidades(
            @RequestParam(required = false) List<String> tiposAtivo,
            @RequestParam(required = false) List<String> vereditos,
            @RequestParam(required = false) String setor,
            @RequestParam(required = false) String busca,
            @RequestParam(required = false, defaultValue = "SCORE") String ordenarPor,
            @RequestParam(required = false, defaultValue = "25") Integer limite,
            @RequestParam(required = false, defaultValue = "1") Integer pagina,
            @RequestParam(required = false) String mercado
    ) {
        try {
            return ResponseEntity.ok(marketCatalogService.searchOpportunities(
                    tiposAtivo, vereditos, setor, busca, ordenarPor, limite, pagina, mercado
            ));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("status", "ERRO", "message", e.getMessage()));
        }
    }

    @GetMapping("/global/oportunidades")
    public ResponseEntity<?> getGlobalOportunidades(
            @RequestParam(required = false) List<String> subClasse,
            @RequestParam(required = false) String setor,
            @RequestParam(required = false) String tag,
            @RequestParam(required = false) List<String> veredito,
            @RequestParam(required = false) List<String> vereditos,
            @RequestParam(required = false) String busca,
            @RequestParam(required = false) String ordenar,
            @RequestParam(required = false) String ordenarPor,
            @RequestParam(required = false, defaultValue = "1") Integer pagina,
            @RequestParam(required = false) Integer tamanho,
            @RequestParam(required = false) Integer limite
    ) {
        try {
            List<String> effVereditos = (veredito != null && !veredito.isEmpty()) ? veredito : vereditos;
            String effSort = (ordenar != null && !ordenar.isBlank())
                    ? ordenar
                    : ((ordenarPor != null && !ordenarPor.isBlank()) ? ordenarPor : "SCORE");
            Integer effSize = tamanho != null ? tamanho : (limite != null ? limite : 20);
            return ResponseEntity.ok(marketCatalogService.searchGlobalOpportunities(
                    subClasse, setor, tag, effVereditos, busca, effSort, pagina, effSize
            ));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("status", "ERRO", "message", e.getMessage()));
        }
    }

    @GetMapping("/mercado/cotacao-rapida")
    public ResponseEntity<?> cotacaoRapida(@RequestParam String ticker) {
        return marketCatalogService.getQuickQuote(ticker)
                .<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.status(404).body(Map.of(
                        "status", "NAO_ENCONTRADO",
                        "message", "Cotacao rapida nao localizada para '" + ticker + "'."
                )));
    }

    @PostMapping("/mercado/sincronizar")
    public ResponseEntity<MarketCatalogService.SyncResult> sincronizarMercado() {
        return ResponseEntity.ok(marketCatalogService.syncFullCatalog());
    }

    @GetMapping({"/assets/{ticker}", "/ativos/{ticker}"})
    public ResponseEntity<?> getAssetDetail(
            @PathVariable String ticker,
            @RequestParam(required = false, defaultValue = "1A") String periodo
    ) {
        try {
            return portfolioService.getAssetDetail(ticker, periodo)
                    .<ResponseEntity<?>>map(ResponseEntity::ok)
                    .orElseGet(() -> ResponseEntity.status(404).body(Map.of(
                            "status", "NAO_ENCONTRADO",
                            "message", "Ticker '" + ticker.toUpperCase() + "' nao foi localizado. Confira o codigo (ex: PETR4, ITUB4, XPML11, AAPL)."
                    )));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("status", "ERRO", "message", e.getMessage()));
        }
    }

    @PostMapping("/portfolio/quick-add")
    public ResponseEntity<?> quickAddAsset(@RequestBody PortfolioService.QuickAddRequest request) {
        try {
            PortfolioService.QuickAddResult result = portfolioService.quickAddAsset(request);
            return ResponseEntity.ok(result);
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of(
                    "status", "ERRO",
                    "message", e.getMessage()
            ));
        }
    }

    @PostMapping("/portfolio/import-preview")
    public ResponseEntity<?> previewImport(@RequestParam("file") MultipartFile file) {
        try {
            if (file == null || file.isEmpty()) {
                return ResponseEntity.badRequest().body(Map.of(
                        "status", "ERRO",
                        "message", "Selecione um arquivo CSV ou Excel (.xlsx / .xls) valido."
                ));
            }
            B3CsvImporter.SmartImportPreview preview = portfolioService.previewImport(
                    file.getBytes(), file.getOriginalFilename()
            );
            return ResponseEntity.ok(preview);
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of(
                    "status", "ERRO",
                    "message", e.getMessage()
            ));
        }
    }

    @PostMapping("/portfolio/import-confirm")
    public ResponseEntity<Map<String, Object>> confirmImport(
            @RequestBody PortfolioService.ConfirmImportRequest request
    ) {
        try {
            int inserted = portfolioService.confirmImport(request);
            return ResponseEntity.ok(Map.of(
                    "status", "OK",
                    "insertedRows", inserted,
                    "message", inserted > 0
                            ? inserted + " novos lancamentos importados na sua carteira."
                            : "Nenhum lancamento novo (registros duplicados foram ignorados)."
            ));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of(
                    "status", "ERRO",
                    "message", e.getMessage()
            ));
        }
    }

    @PostMapping("/portfolio/import-csv")
    public ResponseEntity<Map<String, Object>> importCsv(@RequestParam("file") MultipartFile file) {
        try {
            int inserted = portfolioService.importCsv(file.getInputStream(), file.getOriginalFilename());
            return ResponseEntity.ok(Map.of(
                    "status", "OK",
                    "insertedRows", inserted,
                    "message", inserted > 0
                            ? inserted + " novos lancamentos importados no SQLite."
                            : "Nenhum lancamento novo (registros duplicados foram ignorados)."
            ));
        } catch (Exception e) {
            return ResponseEntity.badRequest().body(Map.of(
                    "status", "ERRO",
                    "message", e.getMessage()
            ));
        }
    }

    @GetMapping("/portfolio/ai-status")
    public Map<String, Object> getAiStatus() {
        return aiCopilotService.getAiStatus();
    }

    @PostMapping("/portfolio/ai-config")
    public Map<String, Object> updateAiConfig(@RequestBody AiConfigUpdateRequest request) {
        return aiCopilotService.updateAiConfig(request.apiKey(), request.model(), request.clearKey());
    }

    @PostMapping("/portfolio/ai-explain")
    public AiExplainResponse explainPortfolio() {
        return aiCopilotService.explainPortfolio();
    }

    @PostMapping("/portfolio/ai-chat")
    public AiChatResponse chatPortfolio(@RequestBody AiChatRequest request) {
        return aiCopilotService.chat(request);
    }

    @GetMapping("/portfolio/sql-insights")
    public List<Map<String, Object>> getSqlInsights() {
        return portfolioService.getSqlAuditInsights();
    }
}
