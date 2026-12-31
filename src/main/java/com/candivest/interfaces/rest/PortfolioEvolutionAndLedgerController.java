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
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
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

    @GetMapping("/resumo")
    public ResponseEntity<?> getResumo(
            @RequestParam(required = false) BigDecimal aporte,
            @RequestParam(required = false, defaultValue = "BRL") String moeda
    ) {
        try {
            return ResponseEntity.ok(portfolioService.getConsolidatedPortfolio(aporte, moeda));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("status", "ERRO", "message", e.getMessage()));
        }
    }

    @PostMapping("/lote")
    public ResponseEntity<?> cadastrarEmLote(@RequestBody JsonNode body) {
        try {
            List<PortfolioLedgerService.BatchItemRequest> items;
            if (body.isArray()) {
                items = objectMapper.convertValue(body, new TypeReference<>() {});
            } else if (body.has("itens") && body.get("itens").isArray()) {
                items = objectMapper.convertValue(body.get("itens"), new TypeReference<>() {});
            } else if (body.has("items") && body.get("items").isArray()) {
                items = objectMapper.convertValue(body.get("items"), new TypeReference<>() {});
            } else {
                return ResponseEntity.badRequest().body(Map.of(
                        "status", "ERRO",
                        "message", "Envie uma lista JSON de ativos: [{ ticker, quantidade, precoMedio, dataOperacao, moeda }]."
                ));
            }
            return ResponseEntity.ok(ledgerService.registerBatch(items));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("status", "ERRO", "message", e.getMessage()));
        }
    }

    @GetMapping("/evolucao")
    public ResponseEntity<?> getEvolucao(
            @RequestParam(required = false, defaultValue = "1A") String periodo,
            @RequestParam(required = false, defaultValue = "BRL") String moeda
    ) {
        try {
            return ResponseEntity.ok(analyticsService.getEvolution(periodo, moeda));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("status", "ERRO", "message", e.getMessage()));
        }
    }

    @GetMapping("/proventos-agenda")
    public ResponseEntity<?> getProventosAgenda(
            @RequestParam(required = false, defaultValue = "BRL") String moeda,
            @RequestParam(required = false, defaultValue = "1A") String periodo
    ) {
        try {
            return ResponseEntity.ok(analyticsService.getDividendsAgenda(moeda, periodo));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("status", "ERRO", "message", e.getMessage()));
        }
    }

    @PostMapping("/operacoes")
    public ResponseEntity<?> registrarOperacao(@RequestBody PortfolioLedgerService.CreateOperationRequest request) {
        try {
            return ResponseEntity.ok(ledgerService.registerOperation(request));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("status", "ERRO", "message", e.getMessage()));
        }
    }

    @GetMapping("/atividade")
    public ResponseEntity<?> listarAtividade(
            @RequestParam(required = false) String ticker,
            @RequestParam(required = false) String tipoOperacao,
            @RequestParam(required = false) String tipoAtivo,
            @RequestParam(required = false) String mes,
            @RequestParam(required = false, defaultValue = "200") Integer limite
    ) {
        try {
            return ResponseEntity.ok(ledgerService.listActivity(ticker, tipoOperacao, tipoAtivo, mes, limite));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("status", "ERRO", "message", e.getMessage()));
        }
    }

    @GetMapping("/imposto-renda")
    public ResponseEntity<?> getImpostoRenda(@RequestParam(required = false) String mes) {
        try {
            return ResponseEntity.ok(taxReportService.calculateMonthlyReport(mes));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("status", "ERRO", "message", e.getMessage()));
        }
    }

    @GetMapping("/metas")
    public ResponseEntity<?> getMetas() {
        return ResponseEntity.ok(allocationTargetService.getTargets());
    }

    @PutMapping("/metas")
    public ResponseEntity<?> atualizarMetas(@RequestBody JsonNode body) {
        try {
            Map<String, BigDecimal> rawTargets = extractTargetsMap(body);
            return ResponseEntity.ok(allocationTargetService.saveTargets(rawTargets));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("status", "ERRO", "message", e.getMessage()));
        }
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
