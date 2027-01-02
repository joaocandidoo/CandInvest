package com.candivest.interfaces.rest;

import com.candivest.application.AllocationTargetService;
import com.candivest.application.PortfolioAnalyticsService;
import com.candivest.application.PortfolioLedgerService;
import com.candivest.application.PortfolioService;
import com.candivest.application.TaxReportService;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/carteira")
public class PortfolioEvolutionAndLedgerController {

    private final PortfolioLedgerService ledgerService;
    private final PortfolioAnalyticsService analyticsService;
    private final TaxReportService taxReportService;
    private final AllocationTargetService allocationTargetService;
    private final PortfolioService portfolioService;
    private final ObjectMapper objectMapper;

    public PortfolioEvolutionAndLedgerController(
            PortfolioLedgerService ledgerService,
            PortfolioAnalyticsService analyticsService,
            TaxReportService taxReportService,
            AllocationTargetService allocationTargetService,
            PortfolioService portfolioService,
            ObjectMapper objectMapper
    ) {
        this.ledgerService = ledgerService;
        this.analyticsService = analyticsService;
        this.taxReportService = taxReportService;
        this.allocationTargetService = allocationTargetService;
        this.portfolioService = portfolioService;
        this.objectMapper = objectMapper;
    }

    public record UpsertAssetRequest(
            String ticker,
            BigDecimal quantidade,
            BigDecimal precoMedio,
            BigDecimal precoUnitario,
            String tipoAtivo,
            Boolean substituirPosicao
    ) {
        BigDecimal resolvedPrice() {
            return precoMedio != null ? precoMedio : precoUnitario;
        }
    }

    @GetMapping("/resumo")
    public ResponseEntity<?> getResumo(
            @RequestParam(required = false) BigDecimal aporte,
            @RequestParam(required = false, defaultValue = "BRL") String moeda
    ) {
        return ResponseEntity.ok(portfolioService.getConsolidatedPortfolio(aporte, moeda));
    }

    @PostMapping("/ativos")
    public ResponseEntity<?> adicionarAtivo(@RequestBody UpsertAssetRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("Informe ticker, quantidade e precoMedio do ativo.");
        }
        boolean replace = Boolean.TRUE.equals(request.substituirPosicao());
        return ResponseEntity.ok(portfolioService.quickAddAsset(
                request.ticker(), request.quantidade(), request.resolvedPrice(), request.tipoAtivo(), replace
        ));
    }

    @RequestMapping(value = "/ativos/{ticker}", method = {RequestMethod.PUT, RequestMethod.PATCH})
    public ResponseEntity<?> atualizarPosicao(
            @PathVariable String ticker,
            @RequestBody UpsertAssetRequest request
    ) {
        if (request == null) {
            throw new IllegalArgumentException("Informe os campos da posicao a atualizar.");
        }
        return portfolioService.updateAssetPosition(
                        ticker, request.quantidade(), request.resolvedPrice(), request.tipoAtivo()
                )
                .<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.status(404).body(Map.of(
                        "status", "NAO_ENCONTRADO",
                        "message", "Ativo '" + ticker.toUpperCase() + "' nao encontrado na sua carteira."
                )));
    }

    @DeleteMapping("/ativos/{ticker}")
    public ResponseEntity<?> removerAtivo(@PathVariable String ticker) {
        return portfolioService.removeAssetPosition(ticker)
                .<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.status(404).body(Map.of(
                        "status", "NAO_ENCONTRADO",
                        "message", "Ativo '" + ticker.toUpperCase() + "' nao encontrado na sua carteira."
                )));
    }

    @GetMapping("/simular-dividendos")
    public ResponseEntity<?> simularDividendosGet(
            @RequestParam(required = false) BigDecimal aporteMensal,
            @RequestParam(required = false) Integer horizonteAnos,
            @RequestParam(required = false) Double dyAnualPct,
            @RequestParam(required = false) Boolean reinvestirDividendos,
            @RequestParam(required = false) Double ntnbRealPct,
            @RequestParam(required = false) Double bazinPisoPct,
            @RequestParam(required = false) BigDecimal rendaMensalAlvo
    ) {
        return ResponseEntity.ok(portfolioService.simulateDividends(
                new PortfolioService.DividendSimulationRequest(
                        aporteMensal, horizonteAnos, dyAnualPct, reinvestirDividendos,
                        ntnbRealPct, bazinPisoPct, rendaMensalAlvo
                )
        ));
    }

    @PostMapping("/simular-dividendos")
    public ResponseEntity<?> simularDividendosPost(
            @RequestBody(required = false) PortfolioService.DividendSimulationRequest request
    ) {
        return ResponseEntity.ok(portfolioService.simulateDividends(request));
    }

    @PostMapping("/lote")
    public ResponseEntity<?> cadastrarEmLote(@RequestBody JsonNode body) {
        List<PortfolioLedgerService.BatchItemRequest> items;
        if (body.isArray()) {
            items = objectMapper.convertValue(body, new TypeReference<>() {});
        } else if (body.has("itens") && body.get("itens").isArray()) {
            items = objectMapper.convertValue(body.get("itens"), new TypeReference<>() {});
        } else if (body.has("items") && body.get("items").isArray()) {
            items = objectMapper.convertValue(body.get("items"), new TypeReference<>() {});
        } else {
            throw new IllegalArgumentException(
                    "Envie uma lista JSON de ativos: [{ ticker, quantidade, precoMedio, dataOperacao, moeda }]."
            );
        }
        return ResponseEntity.ok(ledgerService.registerBatch(items));
    }

    @GetMapping("/evolucao")
    public ResponseEntity<?> getEvolucao(
            @RequestParam(required = false, defaultValue = "1A") String periodo,
            @RequestParam(required = false, defaultValue = "BRL") String moeda
    ) {
        return ResponseEntity.ok(analyticsService.getEvolution(periodo, moeda));
    }

    @GetMapping("/proventos-agenda")
    public ResponseEntity<?> getProventosAgenda(
            @RequestParam(required = false, defaultValue = "BRL") String moeda,
            @RequestParam(required = false, defaultValue = "1A") String periodo
    ) {
        return ResponseEntity.ok(analyticsService.getDividendsAgenda(moeda, periodo));
    }

    @PostMapping("/operacoes")
    public ResponseEntity<?> registrarOperacao(@RequestBody PortfolioLedgerService.CreateOperationRequest request) {
        return ResponseEntity.ok(ledgerService.registerOperation(request));
    }

    @GetMapping("/atividade")
    public ResponseEntity<?> listarAtividade(
            @RequestParam(required = false) String ticker,
            @RequestParam(required = false) String tipoOperacao,
            @RequestParam(required = false) String tipoAtivo,
            @RequestParam(required = false) String mes,
            @RequestParam(required = false, defaultValue = "200") Integer limite
    ) {
        return ResponseEntity.ok(ledgerService.listActivity(ticker, tipoOperacao, tipoAtivo, mes, limite));
    }

    @GetMapping("/imposto-renda")
    public ResponseEntity<?> getImpostoRenda(@RequestParam(required = false) String mes) {
        return ResponseEntity.ok(taxReportService.calculateMonthlyReport(mes));
    }

    @GetMapping("/metas")
    public ResponseEntity<?> getMetas() {
        return ResponseEntity.ok(allocationTargetService.getTargets());
    }

    @PutMapping("/metas")
    public ResponseEntity<?> atualizarMetas(@RequestBody JsonNode body) {
        Map<String, BigDecimal> rawTargets = extractTargetsMap(body);
        return ResponseEntity.ok(allocationTargetService.saveTargets(rawTargets));
    }

    private Map<String, BigDecimal> extractTargetsMap(JsonNode body) {
        Map<String, BigDecimal> out = new LinkedHashMap<>();
        if (body == null || body.isNull()) {
            return out;
        }
        JsonNode metasNode = body.has("metas") ? body.get("metas") : body;
        if (metasNode.isArray()) {
            for (JsonNode n : metasNode) {
                String classe = n.path("classe").asText("");
                if (n.hasNonNull("percentualAlvo")) {
                    out.put(classe, n.get("percentualAlvo").decimalValue());
                }
            }
            return out;
        }
        if (metasNode.isObject()) {
            metasNode.fields().forEachRemaining(e -> {
                if (e.getValue() != null && e.getValue().isNumber()) {
                    out.put(e.getKey(), e.getValue().decimalValue());
                }
            });
        }
        return out;
    }
}
