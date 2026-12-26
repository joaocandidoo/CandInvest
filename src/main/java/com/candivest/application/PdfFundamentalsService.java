package com.candivest.application;

import com.candivest.domain.config.AiProperties;
import com.candivest.domain.model.AssetFundamentals;
import com.candivest.domain.model.AssetType;
import com.candivest.domain.model.ExtractedFundamentals;
import com.candivest.domain.model.PdfAnalysisResponse;
import com.candivest.domain.model.QualitativeRedFlags;
import com.candivest.infrastructure.ai.AiCacheRepository;
import com.candivest.infrastructure.ai.GeminiApiClient;
import com.candivest.infrastructure.ai.RuntimeAiConfigService;
import com.candivest.infrastructure.market.B3MarketDataClient;
import com.candivest.infrastructure.persistence.FundamentalRepository;
import com.candivest.infrastructure.persistence.RedFlagRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Extrai fundamentos estruturados de PDFs (gemini-helium) e audita Red Flags calibradas (gemini-decision-2), exigindo confirmacao humana antes de gravar.
@Service
public class PdfFundamentalsService {

    private static final String DISCLAIMER =
            "Estudo tecnico quantitativo e qualitativo baseado na tese Candivest. Revise os numeros antes de confirmar; nao constitui recomendacao de investimento.";
    private static final Pattern TICKER_PATTERN = Pattern.compile("\\b([A-Z]{4}(?:3|4|5|6|11))\\b");

    private final GeminiApiClient geminiApiClient;
    private final AiCacheRepository cacheRepository;
    private final FundamentalRepository fundamentalRepository;
    private final RedFlagRepository redFlagRepository;
    private final AiProperties aiProperties;
    private final RuntimeAiConfigService runtimeConfig;
    private final ObjectMapper objectMapper;

    public PdfFundamentalsService(
            GeminiApiClient geminiApiClient,
            AiCacheRepository cacheRepository,
            FundamentalRepository fundamentalRepository,
            RedFlagRepository redFlagRepository,
            AiProperties aiProperties,
            RuntimeAiConfigService runtimeConfig,
            ObjectMapper objectMapper
    ) {
        this.geminiApiClient = geminiApiClient;
        this.cacheRepository = cacheRepository;
        this.fundamentalRepository = fundamentalRepository;
        this.redFlagRepository = redFlagRepository;
        this.aiProperties = aiProperties;
        this.runtimeConfig = runtimeConfig;
        this.objectMapper = objectMapper;
    }

    public record ConfirmPdfRequest(
            ExtractedFundamentals extracted,
            QualitativeRedFlags redFlags
    ) {}

    public PdfAnalysisResponse analyzePdf(byte[] pdfBytes, String filename) {
        String safeName = filename == null || filename.isBlank() ? "documento.pdf" : filename;
        String activeModel = runtimeConfig.activeModel();
        String cacheKey = AiCacheRepository.sha256Bytes(
                "PDF_EXTRACT_AND_DECISIONS",
                activeModel + "+" + aiProperties.decisionModel(),
                pdfBytes
        );

        Optional<String> cached = cacheRepository.findValid(cacheKey, Instant.now());
        if (cached.isPresent()) {
            try {
                PdfAnalysisResponse prev = objectMapper.readValue(cached.get(), PdfAnalysisResponse.class);
                return new PdfAnalysisResponse(prev.extracted(), prev.redFlags(), prev.engineMode(), true, DISCLAIMER);
            } catch (Exception ignored) {
            }
        }

        if (runtimeConfig.hasApiKey()) {
            Optional<ExtractedFundamentals> extractedOpt = geminiApiClient.extractPdfFundamentals(pdfBytes);
            if (extractedOpt.isPresent()) {
                ExtractedFundamentals ext = extractedOpt.get();
                QualitativeRedFlags flags = geminiApiClient
                        .evaluatePdfRedFlags(pdfBytes, ext.ticker(), safeName)
                        .orElseGet(() -> buildHeuristicRedFlags(pdfBytes, ext.ticker(), safeName, "Fallback local Decisions"));

                PdfAnalysisResponse response = new PdfAnalysisResponse(
                        ext,
                        flags,
                        activeModel + " + " + aiProperties.decisionModel(),
                        false,
                        DISCLAIMER
                );
                cacheResult(cacheKey, response);
                return response;
            }
        }

        ExtractedFundamentals fallbackExt = buildOfflineDraftFromPdf(pdfBytes, safeName);
        QualitativeRedFlags fallbackFlags = buildHeuristicRedFlags(
                pdfBytes, fallbackExt.ticker(), safeName, "Fallback Offline (conecte Gemini na aba IA)"
        );
        return new PdfAnalysisResponse(
                fallbackExt,
                fallbackFlags,
                "Fallback Deterministico Local (sem GEMINI_API_KEY)",
                false,
                DISCLAIMER
        );
    }

    public AssetFundamentals confirmAndSave(ConfirmPdfRequest request) {
        ExtractedFundamentals e = request.extracted();
        String ticker = B3MarketDataClient.normalizeTicker(e.ticker());
        if (ticker.isBlank()) {
            throw new IllegalArgumentException("Informe um ticker B3 valido antes de confirmar.");
        }

        AssetType type = parseAssetType(e.assetClass(), ticker);
        boolean isFinancial = e.sector() != null && e.sector().toLowerCase(Locale.ROOT).contains("financ");
        double vpa = e.bookValuePerShare() > 0
                ? e.bookValuePerShare()
                : (e.pvp() > 0 && e.currentPrice() > 0 ? e.currentPrice() / e.pvp() : e.currentPrice());
        double avgDiv = e.currentPrice() > 0 && e.dividendYield12m() > 0
                ? e.currentPrice() * e.dividendYield12m()
                : 0.0;

        var existing = fundamentalRepository.findAllAsMap().get(ticker);

        AssetFundamentals updated = new AssetFundamentals(
                ticker,
                e.name() == null || e.name().isBlank() ? ticker : e.name().trim(),
                type,
                e.sector() == null || e.sector().isBlank() ? (type.isFii() ? "FII" : "Acoes B3") : e.sector().trim(),
                existing != null ? existing.financialSector() : isFinancial,
                existing != null && existing.cyclical(),
                true,
                e.currentPrice() > 0 ? e.currentPrice() : (existing != null ? existing.referencePrice() : 10.0),
                vpa,
                existing != null ? existing.eps() : 0.0,
                avgDiv > 0 ? avgDiv : (existing != null ? existing.avgDividendPerShare() : 0.0),
                e.dividendYield12m(),
                e.roe(),
                existing != null && existing.roe5yAvg() > 0 ? existing.roe5yAvg() : e.roe(),
                e.netDebtToEbitda(),
                existing != null && existing.currentRatio() > 0 ? existing.currentRatio() : 1.5,
                e.payoutRatio(),
                false,
                false,
                false,
                false,
                existing != null ? existing.piotroskiScore() : 7,
                existing != null ? existing.altmanZDoublePrime() : 6.0,
                e.dailyLiquidity(),
                e.vacancyRate(),
                e.largestTenantShare(),
                existing != null ? existing.targetWeight() : 0.15,
                e.summary(),
                buildRiskSummary(e.summary(), request.redFlags()),
                "PDF Revisado pelo Usuario",
                LocalDate.now().toString()
        );

        fundamentalRepository.upsertAll(List.of(updated));

        if (request.redFlags() != null) {
            QualitativeRedFlags normalizedFlags = new QualitativeRedFlags(
                    ticker,
                    request.redFlags().creditOrTenantRisk(),
                    request.redFlags().regulatoryOrProvisionRisk(),
                    request.redFlags().dilutionOrNonRecurringDy(),
                    request.redFlags().sourceDocument(),
                    request.redFlags().model(),
                    LocalDate.now().toString()
            );
            redFlagRepository.upsert(normalizedFlags);
        }

        return updated;
    }

    private void cacheResult(String cacheKey, PdfAnalysisResponse response) {
        try {
            cacheRepository.save(
                    cacheKey,
                    "PDF_EXTRACT_AND_DECISIONS",
                    response.engineMode(),
                    objectMapper.writeValueAsString(response),
                    Instant.now(),
                    Duration.ofHours(Math.max(1, aiProperties.cacheTtlHours()))
            );
        } catch (Exception ignored) {
        }
    }

    private ExtractedFundamentals buildOfflineDraftFromPdf(byte[] pdfBytes, String filename) {
        String rawText = new String(pdfBytes == null ? new byte[0] : pdfBytes, StandardCharsets.ISO_8859_1);
        String sourceProbe = filename.toUpperCase(Locale.ROOT) + " " + rawText;
        Matcher m = TICKER_PATTERN.matcher(sourceProbe);
        String guessedTicker = m.find() ? m.group(1) : "HGLG11";

        var existing = fundamentalRepository.findAllAsMap().get(guessedTicker);
        if (existing != null) {
            double pvp = existing.bookValuePerShare() > 0 ? existing.referencePrice() / existing.bookValuePerShare() : 1.0;
            return new ExtractedFundamentals(
                    existing.ticker(),
                    existing.name(),
                    existing.assetType().name(),
                    existing.sector(),
                    existing.referencePrice(),
                    existing.bookValuePerShare(),
                    Math.round(pvp * 100.0) / 100.0,
                    existing.dividendYield12m(),
                    existing.dailyLiquidity(),
                    existing.vacancyRate(),
                    existing.largestTenantShare(),
                    existing.netDebtToEbitda(),
                    existing.roe(),
                    existing.payoutRatio(),
                    "Rascunho offline preenchido a partir da base local para " + guessedTicker + ". Conecte sua chave Gemini na aba IA para extracao automatica."
            );
        }

        String assetClass = guessedTicker.endsWith("11") ? "FII_TIJOLO" : "ACAO";
        return new ExtractedFundamentals(
                guessedTicker,
                guessedTicker,
                assetClass,
                assetClass.startsWith("FII") ? "FII" : "Acoes B3",
                0.0, 0.0, 1.0, 0.0, 1_500_000.0, 0.0, 0.10, 0.0, 0.15, 0.60,
                "Modo offline sem GEMINI_API_KEY: preencha/revise os indicadores do documento '" + filename + "' antes de confirmar."
        );
    }

    private QualitativeRedFlags buildHeuristicRedFlags(byte[] pdfBytes, String ticker, String docName, String modeLabel) {
        String lower = new String(pdfBytes == null ? new byte[0] : pdfBytes, StandardCharsets.ISO_8859_1)
                .toLowerCase(Locale.ROOT);
        double threshold = aiProperties.redFlagThreshold();

        double creditP = (lower.contains("inadimpl") || lower.contains("recuperacao judicial") || lower.contains("calote")) ? 0.72 : 0.12;
        double regP = (lower.contains("concessao") || lower.contains("aneel") || lower.contains("provisao")) ? 0.68 : 0.15;
        double dilP = (lower.contains("subscricao") || lower.contains("diluic") || lower.contains("nao recorrente")) ? 0.64 : 0.10;

        return new QualitativeRedFlags(
                ticker == null ? "N/D" : ticker.toUpperCase(Locale.ROOT),
                new QualitativeRedFlags.RedFlagItem(
                        "Inadimplencia relevante ou concentracao em CRIs/inquilinos",
                        creditP, Math.max(creditP, 1.0 - creditP), creditP >= threshold
                ),
                new QualitativeRedFlags.RedFlagItem(
                        "Risco regulatorio, concessao ou provisao extraordinaria",
                        regP, Math.max(regP, 1.0 - regP), regP >= threshold
                ),
                new QualitativeRedFlags.RedFlagItem(
                        "Diluicao recorrente ou dividendo nao recorrente no DY",
                        dilP, Math.max(dilP, 1.0 - dilP), dilP >= threshold
                ),
                docName,
                modeLabel,
                LocalDate.now().toString()
        );
    }

    private AssetType parseAssetType(String raw, String ticker) {
        if (raw != null) {
            try {
                return AssetType.valueOf(raw.trim().toUpperCase(Locale.ROOT));
            } catch (Exception ignored) {
            }
        }
        return ticker.endsWith("11") ? AssetType.FII_TIJOLO : AssetType.ACAO;
    }

    private String buildRiskSummary(String summary, QualitativeRedFlags flags) {
        if (flags == null) return summary;
        StringBuilder sb = new StringBuilder();
        if (flags.creditOrTenantRisk().triggered()) {
            sb.append("[Red Flag Credito/Inquilinos P=").append(Math.round(flags.creditOrTenantRisk().noulProbability() * 100)).append("%] ");
        }
        if (flags.regulatoryOrProvisionRisk().triggered()) {
            sb.append("[Red Flag Regulatorio/Provisao P=").append(Math.round(flags.regulatoryOrProvisionRisk().noulProbability() * 100)).append("%] ");
        }
        if (flags.dilutionOrNonRecurringDy().triggered()) {
            sb.append("[Red Flag Diluicao/DY Nao Recorrente P=").append(Math.round(flags.dilutionOrNonRecurringDy().noulProbability() * 100)).append("%] ");
        }
        sb.append(summary == null ? "" : summary);
        return sb.toString().trim();
    }
}
