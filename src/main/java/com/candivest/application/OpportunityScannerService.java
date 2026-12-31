package com.candivest.application;

import com.candivest.domain.model.AllocationMode;
import com.candivest.domain.model.AssetFundamentals;
import com.candivest.domain.model.AssetType;
import com.candivest.domain.model.MarketCatalogItem;
import com.candivest.domain.model.OpportunitiesNowResponse;
import com.candivest.domain.model.PortfolioPosition;
import com.candivest.domain.model.ThesisEvaluation;
import com.candivest.domain.model.TipoAtivo;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import com.candivest.domain.model.Verdict;
import com.candivest.domain.service.PositionCalculator;
import com.candivest.domain.service.ThesisEngine;
import com.candivest.infrastructure.market.B3MarketDataClient;
import com.candivest.infrastructure.market.MarketDataProvider;
import com.candivest.infrastructure.persistence.FundamentalRepository;
import com.candivest.infrastructure.persistence.TradeRepository;
import com.candivest.infrastructure.security.UserContextHolder;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

// Varre ativos da B3 em tempo real (Oportunidades Agora para COMPRAR imediato + ranking completo do radar para explorar alternativas no chat).
@Service
public class OpportunityScannerService {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss");

    private final FundamentalRepository fundamentalRepository;
    private final TradeRepository tradeRepository;
    private final PositionCalculator positionCalculator;
    private final MarketDataProvider marketDataProvider;
    private final ThesisEngine thesisEngine;
    private final RadarProperties radarProperties;
    private final MarketCatalogService marketCatalogService;
    private final AllocationTargetService allocationTargetService;
    private final FxRateService fxRateService;

    private volatile CachedRadar cachedFullRadar;

    public OpportunityScannerService(
            FundamentalRepository fundamentalRepository,
            TradeRepository tradeRepository,
            PositionCalculator positionCalculator,
            MarketDataProvider marketDataProvider,
            ThesisEngine thesisEngine,
            RadarProperties radarProperties,
            MarketCatalogService marketCatalogService,
            AllocationTargetService allocationTargetService,
            FxRateService fxRateService
    ) {
        this.fundamentalRepository = fundamentalRepository;
        this.tradeRepository = tradeRepository;
        this.positionCalculator = positionCalculator;
        this.marketDataProvider = marketDataProvider;
        this.thesisEngine = thesisEngine;
        this.radarProperties = radarProperties;
        this.marketCatalogService = marketCatalogService;
        this.allocationTargetService = allocationTargetService;
        this.fxRateService = fxRateService;
    }

    public record RadarCandidate(
            String ticker,
            String name,
            AssetType assetType,
            String sector,
            boolean inPortfolio,
            BigDecimal livePrice,
            String quoteProvider,
            String quoteTimeDisplay,
            BigDecimal dividendYieldPct,
            Verdict verdict,
            int candivestScore,
            BigDecimal applicableCeiling,
            BigDecimal safetyMarginPct,
            BigDecimal pvpRatio,
            BigDecimal spreadOverNtnbPp,
            String shortSummary,
            String risks,
            String catalysts,
            String fonteDados,
            List<String> camposFaltantes
    ) {}

    public OpportunitiesNowResponse scanNow() {
        Map<String, AssetFundamentals> localMap = fundamentalRepository.findAllAsMap();
        Set<String> tickersToScan = buildUniverse(localMap);
        Set<String> owned = findOwnedTickers();

        List<OpportunitiesNowResponse.OpportunityItem> approved = tickersToScan.parallelStream()
                .map(ticker -> evaluateCandidate(ticker, localMap.get(ticker), owned.contains(ticker), true))
                .filter(Objects::nonNull)
                .filter(c -> c.verdict() == Verdict.COMPRAR)
                .sorted(Comparator.comparingInt(RadarCandidate::candivestScore).reversed())
                .map(c -> new OpportunitiesNowResponse.OpportunityItem(
                        c.ticker(), c.name(), c.assetType(), c.sector(),
                        c.livePrice(), c.quoteProvider(), c.quoteTimeDisplay(),
                        c.applicableCeiling(), c.safetyMarginPct(), c.pvpRatio(),
                        c.spreadOverNtnbPp(), c.candivestScore(), c.shortSummary()
                ))
                .toList();

        ZonedDateTime now = ZonedDateTime.now(ZoneId.systemDefault());
        return new OpportunitiesNowResponse(
                now.toInstant().toString(),
                now.format(TIME_FMT),
                tickersToScan.size(),
                approved.size(),
                approved
        );
    }

    public List<RadarCandidate> scanFullRadar() {
        Set<String> owned = findOwnedTickers();
        CachedRadar snap = this.cachedFullRadar;
        if (snap != null && Duration.between(snap.createdAt(), Instant.now()).getSeconds() < 45) {
            return snap.candidates().stream()
                    .map(c -> withOwnership(c, owned.contains(c.ticker())))
                    .toList();
        }

        Map<String, AssetFundamentals> localMap = fundamentalRepository.findAllAsMap();
        Set<String> tickersToScan = buildUniverse(localMap);

        List<RadarCandidate> ranked = tickersToScan.parallelStream()
                .map(ticker -> evaluateCandidate(ticker, localMap.get(ticker), owned.contains(ticker), false))
                .filter(Objects::nonNull)
                .sorted(Comparator
                        .comparingInt((RadarCandidate c) -> verdictRank(c.verdict()))
                        .thenComparing(Comparator.comparingInt(RadarCandidate::candivestScore).reversed()))
                .toList();

        this.cachedFullRadar = new CachedRadar(ranked, Instant.now());
        return ranked;
    }

    private static RadarCandidate withOwnership(RadarCandidate c, boolean inPortfolio) {
        if (c.inPortfolio() == inPortfolio) {
            return c;
        }
        return new RadarCandidate(
                c.ticker(), c.name(), c.assetType(), c.sector(), inPortfolio,
                c.livePrice(), c.quoteProvider(), c.quoteTimeDisplay(), c.dividendYieldPct(),
                c.verdict(), c.candivestScore(), c.applicableCeiling(), c.safetyMarginPct(),
                c.pvpRatio(), c.spreadOverNtnbPp(), c.shortSummary(), c.risks(), c.catalysts(),
                c.fonteDados(), c.camposFaltantes()
        );
    }

    private Set<String> buildUniverse(Map<String, AssetFundamentals> localMap) {
        Set<String> tickers = new LinkedHashSet<>(localMap.keySet());
        if (radarProperties.getRadarUniverse() != null) {
            radarProperties.getRadarUniverse().stream()
                    .map(B3MarketDataClient::normalizeTicker)
                    .filter(t -> !t.isBlank())
                    .forEach(tickers::add);
        }
        return tickers;
    }

    private Set<String> findOwnedTickers() {
        long userId = UserContextHolder.getUserIdOrDefault(1L);
        return positionCalculator.consolidate(tradeRepository.findAllOrderedByUser(userId))
                .stream()
                .map(PortfolioPosition::ticker)
                .collect(Collectors.toSet());
    }

    private RadarCandidate evaluateCandidate(
            String ticker,
            AssetFundamentals cachedFund,
            boolean inPortfolio,
            boolean forceFreshQuote
    ) {
        AssetFundamentals fund = cachedFund;
        if (fund == null) {
            Optional<AssetFundamentals> liveOpt = marketDataProvider.fetchLiveFundamentals(ticker);
            if (liveOpt.isEmpty()) {
                return null;
            }
            fund = liveOpt.get();
        }

        MarketDataProvider.Quote quote = forceFreshQuote
                ? marketDataProvider.getFreshQuoteNow(ticker, fund.referencePrice())
                : marketDataProvider.getQuote(ticker, fund.referencePrice());

        if (quote.price().signum() <= 0) {
            return null;
        }

        ThesisEvaluation eval = thesisEngine.evaluate(fund, quote.price());
        String quoteClock = ZonedDateTime.ofInstant(Instant.parse(quote.fetchedAtIso()), ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("HH:mm:ss"));

        double dyPctVal = fund.avgDividendPerShare() > 0 && quote.price().doubleValue() > 0
                ? (fund.avgDividendPerShare() / quote.price().doubleValue()) * 100.0
                : fund.dividendYield12m() * 100.0;

        return new RadarCandidate(
                ticker,
                fund.name(),
                fund.assetType(),
                fund.sector(),
                inPortfolio,
                quote.price(),
                quote.provider(),
                quoteClock,
                BigDecimal.valueOf(dyPctVal).setScale(2, RoundingMode.HALF_UP),
                eval.verdict(),
                eval.candivestScore(),
                eval.applicableCeiling(),
                eval.safetyMarginPct(),
                eval.pvpRatio(),
                eval.spreadOverNtnbPp(),
                eval.shortSummary(),
                fund.risks(),
                fund.catalysts(),
                fund.dataSource(),
                eval.camposFaltantes()
        );
    }

    public record AporteItem(
            String ticker, String name, TipoAtivo tipoAtivo, AssetType assetType, String sector,
            boolean inPortfolio, BigDecimal precoAtual, Verdict verdict, int score,
            BigDecimal dyPct, BigDecimal margemSegurancaPct,
            BigDecimal percentualAporte, BigDecimal valorSugerido, int cotasSugeridas,
            String fonteDados, List<String> camposFaltantes, String moeda,
            BigDecimal precoNativo, BigDecimal cotasFracionadas, BigDecimal rentabilidadeAnualPct
    ) {
        public AporteItem(
                String ticker, String name, TipoAtivo tipoAtivo, AssetType assetType, String sector,
                boolean inPortfolio, BigDecimal precoAtual, Verdict verdict, int score,
                BigDecimal dyPct, BigDecimal margemSegurancaPct,
                BigDecimal percentualAporte, BigDecimal valorSugerido, int cotasSugeridas,
                String fonteDados, List<String> camposFaltantes, String moeda
        ) {
            this(ticker, name, tipoAtivo, assetType, sector, inPortfolio, precoAtual, verdict, score,
                    dyPct, margemSegurancaPct, percentualAporte, valorSugerido, cotasSugeridas,
                    fonteDados, camposFaltantes, moeda, precoAtual, BigDecimal.valueOf(cotasSugeridas), dyPct);
        }
    }

    public record AporteSugestaoResponse(
            BigDecimal valorAporte, List<String> tiposAtivo, String ordenarPor, boolean apenasComprar,
            boolean incluirForaDaCarteira, int qtdOpcoes, int totalElegiveis, int totalRetornado,
            BigDecimal totalDistribuido, String aviso, List<AporteItem> sugestoes,
            String modoAlocacao, String moeda, BigDecimal fxRateUsdBrl,
            Map<String, BigDecimal> alocacaoPorClasse
    ) {}

    public AporteSugestaoResponse sugerirAporte(
            BigDecimal valor, List<String> tiposAtivo, Integer qtdOpcoes, String ordenarPor,
            Boolean apenasComprar, Boolean incluirForaDaCarteira
    ) {
        return sugerirAporte(valor, tiposAtivo, qtdOpcoes, ordenarPor, apenasComprar, incluirForaDaCarteira,
                "TESE_AUTO", "BRL");
    }

    public AporteSugestaoResponse sugerirAporte(
            BigDecimal valor, List<String> tiposAtivo, Integer qtdOpcoes, String ordenarPor,
            Boolean apenasComprar, Boolean incluirForaDaCarteira, String modoAlocacaoParam, String moedaParam
    ) {
        return sugerirAporte(valor, tiposAtivo, qtdOpcoes, ordenarPor, apenasComprar, incluirForaDaCarteira,
                modoAlocacaoParam, moedaParam, null);
    }

    // Motor de aporte conectado ao market_catalog com 3 modos: TESE_AUTO, METAS_USUARIO e HIBRIDO.
    public AporteSugestaoResponse sugerirAporte(
            BigDecimal valor, List<String> tiposAtivo, Integer qtdOpcoes, String ordenarPor,
            Boolean apenasComprar, Boolean incluirForaDaCarteira, String modoAlocacaoParam, String moedaParam,
            String subClasseParam
    ) {
        if (valor == null || valor.signum() <= 0) {
            throw new IllegalArgumentException("Informe um valor de aporte maior que zero.");
        }
        EnumSet<TipoAtivo> allowed = MarketCatalogService.parseTiposAtivo(tiposAtivo);
        AllocationMode mode = AllocationMode.parse(modoAlocacaoParam);
        String targetCurrency = fxRateService.normalizeCurrency(moedaParam);
        BigDecimal rawUsdBrl = fxRateService.getUsdBrlRate() != null ? fxRateService.getUsdBrlRate().rate() : null;
        BigDecimal usdBrl = (rawUsdBrl != null && rawUsdBrl.signum() > 0) ? rawUsdBrl : BigDecimal.valueOf(5.75);

        AssetType globalSubClasse = parseGlobalSubClasse(subClasseParam);
        boolean globalOnly = allowed.size() == 1 && allowed.contains(TipoAtivo.GLOBAL);

        String sortKey = ordenarPor == null || ordenarPor.isBlank() ? "SCORE" : ordenarPor.trim().toUpperCase();
        if (!Set.of("SCORE", "MARGEM_SEGURANCA", "DY", "RENTABILIDADE", "LIQUIDEZ", "PVP", "PL").contains(sortKey)) {
            throw new IllegalArgumentException("ordenarPor invalido (use SCORE, MARGEM_SEGURANCA, DY, RENTABILIDADE, LIQUIDEZ, PVP ou PL).");
        }
        boolean onlyBuy = apenasComprar == null || apenasComprar;
        boolean outside = incluirForaDaCarteira == null || incluirForaDaCarteira;
        int qtd = qtdOpcoes == null ? 5 : Math.max(0, Math.min(qtdOpcoes, 100));

        List<MarketCatalogItem> eligible = marketCatalogService
                .queryForContribution(allowed, mode == AllocationMode.METAS_USUARIO ? false : onlyBuy, sortKey)
                .stream()
                .filter(c -> c != null && c.tipoAtivo() != null)
                .filter(c -> outside || c.inPortfolio())
                .filter(c -> c.price() != null && c.price().signum() > 0)
                .filter(c -> !globalOnly || c.tipoAtivo() == TipoAtivo.GLOBAL)
                .filter(c -> globalSubClasse == null
                        || c.tipoAtivo() != TipoAtivo.GLOBAL
                        || c.assetType() == globalSubClasse)
                .toList();

        if (mode == AllocationMode.METAS_USUARIO && onlyBuy) {
            List<MarketCatalogItem> buyOnly = eligible.stream().filter(c -> c.verdict() == Verdict.COMPRAR).toList();
            if (!buyOnly.isEmpty()) {
                eligible = buyOnly;
            }
        }

        int totalElegiveis = eligible.size();
        BigDecimal valorScaled = valor.setScale(2, RoundingMode.HALF_UP);
        int maxByCents = valorScaled.movePointRight(2).intValue();
        int effectiveLimit = qtd == 0 ? eligible.size() : Math.min(qtd, eligible.size());
        if (maxByCents > 0) {
            effectiveLimit = Math.min(effectiveLimit, maxByCents);
        }

        List<AporteItem> items = new ArrayList<>();
        Map<String, BigDecimal> alocacaoPorClasse = new LinkedHashMap<>();
        BigDecimal distributed = BigDecimal.ZERO;

        if (mode == AllocationMode.TESE_AUTO || eligible.isEmpty()) {
            List<MarketCatalogItem> chosen = new ArrayList<>(eligible.subList(0, effectiveLimit));
            chosen = pruneUnaffordableWholeShareAssets(chosen, valorScaled, targetCurrency, usdBrl, c -> BigDecimal.valueOf(Math.max(1, c.score())));
            double totalWeight = chosen.stream().mapToDouble(c -> Math.max(1, c.score())).sum();
            for (int i = 0; i < chosen.size(); i++) {
                MarketCatalogItem c = chosen.get(i);
                double share = totalWeight > 0 ? Math.max(1, c.score()) / totalWeight : 0.0;
                BigDecimal amount = i == chosen.size() - 1
                        ? valorScaled.subtract(distributed).setScale(2, RoundingMode.HALF_UP)
                        : valorScaled.multiply(BigDecimal.valueOf(share)).setScale(2, RoundingMode.HALF_UP);
                if (amount.compareTo(BigDecimal.ZERO) <= 0) continue;
                distributed = distributed.add(amount);
                alocacaoPorClasse.merge(c.tipoAtivo().name(), amount, BigDecimal::add);
                items.add(buildAporteItem(c, amount, share * 100.0, targetCurrency, usdBrl));
            }
        } else {
            // METAS_USUARIO e HIBRIDO: prioriza classes mais abaixo do percentual-alvo definido pelo usuario.
            var targetsResp = allocationTargetService.getTargets();
            Map<TipoAtivo, List<MarketCatalogItem>> byClass = new EnumMap<>(TipoAtivo.class);
            for (MarketCatalogItem c : eligible) {
                byClass.computeIfAbsent(c.tipoAtivo(), k -> new ArrayList<>()).add(c);
            }
            Map<TipoAtivo, BigDecimal> classWeights = new EnumMap<>(TipoAtivo.class);
            BigDecimal weightSum = BigDecimal.ZERO;
            for (AllocationTargetService.TargetItem ti : targetsResp.metas()) {
                TipoAtivo classe = TipoAtivo.valueOf(ti.classe());
                if (!byClass.containsKey(classe)) continue;
                BigDecimal deficit = ti.percentualAlvo().subtract(ti.percentualAtual());
                if (deficit.compareTo(BigDecimal.ZERO) > 0) {
                    classWeights.put(classe, deficit);
                    weightSum = weightSum.add(deficit);
                }
            }
            if (weightSum.compareTo(BigDecimal.ZERO) <= 0) {
                for (AllocationTargetService.TargetItem ti : targetsResp.metas()) {
                    TipoAtivo classe = TipoAtivo.valueOf(ti.classe());
                    if (!byClass.containsKey(classe)) continue;
                    if (ti.percentualAlvo().compareTo(BigDecimal.ZERO) > 0) {
                        classWeights.put(classe, ti.percentualAlvo());
                        weightSum = weightSum.add(ti.percentualAlvo());
                    }
                }
            }
            if (weightSum.compareTo(BigDecimal.ZERO) <= 0) {
                for (TipoAtivo classe : byClass.keySet()) {
                    classWeights.put(classe, BigDecimal.ONE);
                    weightSum = weightSum.add(BigDecimal.ONE);
                }
            }

            List<Map.Entry<TipoAtivo, BigDecimal>> orderedClasses = classWeights.entrySet().stream()
                    .sorted(Map.Entry.<TipoAtivo, BigDecimal>comparingByValue().reversed())
                    .toList();

            // Seleciona ate effectiveLimit melhores ativos respeitando classes priorizadas.
            List<MarketCatalogItem> chosen = new ArrayList<>();
            Map<TipoAtivo, List<MarketCatalogItem>> chosenByClass = new EnumMap<>(TipoAtivo.class);
            int remaining = effectiveLimit;
            int idxClass = 0;
            while (remaining > 0 && idxClass < orderedClasses.size() * 2) {
                TipoAtivo classe = orderedClasses.get(idxClass % orderedClasses.size()).getKey();
                List<MarketCatalogItem> pool = byClass.get(classe);
                List<MarketCatalogItem> already = chosenByClass.computeIfAbsent(classe, k -> new ArrayList<>());
                if (already.size() < pool.size()) {
                    MarketCatalogItem next = pool.get(already.size());
                    already.add(next);
                    chosen.add(next);
                    remaining--;
                }
                idxClass++;
            }

            // Remove ativos B3 de lote inteiro que ficariam com 0 cotas e redistribui o valor entre os demais.
            final Map<TipoAtivo, BigDecimal> finalClassWeights = classWeights;
            chosen = pruneUnaffordableWholeShareAssets(chosen, valorScaled, targetCurrency, usdBrl, c -> {
                BigDecimal cw = finalClassWeights.getOrDefault(c.tipoAtivo(), BigDecimal.ONE);
                return mode == AllocationMode.HIBRIDO
                        ? cw.multiply(BigDecimal.valueOf(Math.max(1, c.score())))
                        : cw;
            });

            chosenByClass.clear();
            for (MarketCatalogItem c : chosen) {
                chosenByClass.computeIfAbsent(c.tipoAtivo(), k -> new ArrayList<>()).add(c);
            }

            BigDecimal activeClassWeightSum = chosenByClass.keySet().stream()
                    .map(c -> classWeights.getOrDefault(c, BigDecimal.ZERO))
                    .reduce(BigDecimal.ZERO, BigDecimal::add);

            List<BigDecimal> rawShares = new ArrayList<>(chosen.size());
            BigDecimal rawShareSum = BigDecimal.ZERO;
            for (MarketCatalogItem c : chosen) {
                BigDecimal cw = activeClassWeightSum.compareTo(BigDecimal.ZERO) > 0
                        ? classWeights.getOrDefault(c.tipoAtivo(), BigDecimal.ONE)
                                .divide(activeClassWeightSum, 8, RoundingMode.HALF_UP)
                        : BigDecimal.ONE.divide(BigDecimal.valueOf(Math.max(1, chosen.size())), 8, RoundingMode.HALF_UP);
                List<MarketCatalogItem> siblings = chosenByClass.get(c.tipoAtivo());
                BigDecimal intraShare;
                if (mode == AllocationMode.HIBRIDO) {
                    double sibScoreSum = siblings.stream().mapToDouble(s -> Math.max(1, s.score())).sum();
                    intraShare = BigDecimal.valueOf(Math.max(1, c.score()) / sibScoreSum);
                } else {
                    intraShare = BigDecimal.ONE.divide(BigDecimal.valueOf(siblings.size()), 8, RoundingMode.HALF_UP);
                }
                BigDecimal w = cw.multiply(intraShare);
                rawShares.add(w);
                rawShareSum = rawShareSum.add(w);
            }

            for (int i = 0; i < chosen.size(); i++) {
                MarketCatalogItem c = chosen.get(i);
                BigDecimal shareBd = rawShareSum.compareTo(BigDecimal.ZERO) > 0
                        ? rawShares.get(i).divide(rawShareSum, 8, RoundingMode.HALF_UP)
                        : BigDecimal.ZERO;
                BigDecimal amount = i == chosen.size() - 1
                        ? valorScaled.subtract(distributed).setScale(2, RoundingMode.HALF_UP)
                        : valorScaled.multiply(shareBd).setScale(2, RoundingMode.HALF_UP);
                if (amount.compareTo(BigDecimal.ZERO) <= 0) continue;
                distributed = distributed.add(amount);
                alocacaoPorClasse.merge(c.tipoAtivo().name(), amount, BigDecimal::add);
                items.add(buildAporteItem(c, amount, shareBd.doubleValue() * 100.0, targetCurrency, usdBrl));
            }
        }

        String aviso = items.isEmpty() ? "Nenhum ativo elegivel para os filtros informados." : null;
        return new AporteSugestaoResponse(valorScaled,
                allowed.stream().map(Enum::name).toList(), sortKey, onlyBuy, outside, qtd,
                totalElegiveis, items.size(), distributed, aviso, items,
                mode.name(), targetCurrency, usdBrl, alocacaoPorClasse);
    }

    private static boolean requiresWholeShare(MarketCatalogItem c) {
        if (c == null || c.tipoAtivo() == null) return false;
        if (c.tipoAtivo() == TipoAtivo.GLOBAL || "USD".equalsIgnoreCase(c.moeda())) return false;
        return switch (c.tipoAtivo()) {
            case ACAO, FII, ETF, BDR -> true;
            case RENDA_FIXA, TESOURO_SELIC, FUNDO, GLOBAL -> false;
        };
    }

    private List<MarketCatalogItem> pruneUnaffordableWholeShareAssets(
            List<MarketCatalogItem> initial,
            BigDecimal totalValue,
            String targetCurrency,
            BigDecimal usdBrl,
            java.util.function.Function<MarketCatalogItem, BigDecimal> weightFn
    ) {
        List<MarketCatalogItem> current = new ArrayList<>(initial);
        while (!current.isEmpty()) {
            BigDecimal sumW = current.stream()
                    .map(c -> weightFn.apply(c).max(BigDecimal.ONE))
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            int worstIdx = -1;
            BigDecimal worstPrice = BigDecimal.ZERO;
            for (int i = 0; i < current.size(); i++) {
                MarketCatalogItem c = current.get(i);
                if (!requiresWholeShare(c)) continue;
                BigDecimal priceTarget = fxRateService.convertWithRate(c.price(), c.moeda(), targetCurrency, usdBrl);
                BigDecimal w = weightFn.apply(c).max(BigDecimal.ONE);
                BigDecimal estAmount = sumW.signum() > 0
                        ? totalValue.multiply(w).divide(sumW, 2, RoundingMode.HALF_UP)
                        : BigDecimal.ZERO;
                if (priceTarget.signum() > 0 && estAmount.compareTo(priceTarget) < 0) {
                    if (priceTarget.compareTo(worstPrice) > 0) {
                        worstPrice = priceTarget;
                        worstIdx = i;
                    }
                }
            }
            if (worstIdx < 0) {
                break;
            }
            current.remove(worstIdx);
        }
        return current;
    }

    private AporteItem buildAporteItem(
            MarketCatalogItem c, BigDecimal amountTarget, double sharePct, String targetCurrency, BigDecimal usdBrl
    ) {
        BigDecimal precoNativo = c.price() != null ? c.price().setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO;
        BigDecimal priceTarget = fxRateService.convertWithRate(precoNativo, c.moeda(), targetCurrency, usdBrl);
        boolean isGlobal = c.tipoAtivo() == TipoAtivo.GLOBAL || "USD".equalsIgnoreCase(c.moeda());
        boolean isFixedIncome = c.tipoAtivo() == TipoAtivo.RENDA_FIXA
                || c.tipoAtivo() == TipoAtivo.TESOURO_SELIC
                || c.tipoAtivo() == TipoAtivo.FUNDO;

        BigDecimal cotasFrac;
        int cotas;
        if (priceTarget.signum() > 0) {
            if (isGlobal) {
                cotasFrac = amountTarget.divide(priceTarget, 4, RoundingMode.HALF_UP);
                if (amountTarget.signum() > 0 && cotasFrac.signum() <= 0) {
                    cotasFrac = new BigDecimal("0.0001");
                }
                cotas = cotasFrac.intValue();
            } else if (isFixedIncome) {
                cotasFrac = amountTarget.divide(priceTarget, 2, RoundingMode.DOWN);
                cotas = cotasFrac.intValue();
            } else {
                cotas = amountTarget.divide(priceTarget, 0, RoundingMode.DOWN).intValue();
                cotasFrac = BigDecimal.valueOf(cotas);
            }
        } else {
            cotas = 0;
            cotasFrac = BigDecimal.ZERO;
        }

        BigDecimal rawDy = c.dyPct() != null ? c.dyPct() : BigDecimal.ZERO;
        BigDecimal rawRent = c.rentabilidadeAnualPct() != null ? c.rentabilidadeAnualPct() : BigDecimal.ZERO;
        BigDecimal safeRent = rawRent.compareTo(BigDecimal.ZERO) > 0
                ? rawRent
                : (rawDy.compareTo(BigDecimal.ZERO) > 0 ? rawDy : BigDecimal.ZERO);
        BigDecimal safeDy = isFixedIncome ? safeRent : rawDy.max(BigDecimal.ZERO);

        return new AporteItem(
                c.ticker(), c.name(), c.tipoAtivo(), c.assetType(), c.sector(),
                c.inPortfolio(), priceTarget, c.verdict(), c.score(),
                safeDy,
                c.margemSegurancaPct() != null ? c.margemSegurancaPct() : BigDecimal.ZERO,
                BigDecimal.valueOf(sharePct).setScale(2, RoundingMode.HALF_UP), amountTarget, cotas,
                c.fonteDados(), c.camposFaltantes(), c.moeda(),
                precoNativo, cotasFrac, safeRent
        );
    }

    private static AssetType parseGlobalSubClasse(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String norm = raw.trim().toUpperCase(Locale.ROOT);
        if ("TODOS".equals(norm) || "ALL".equals(norm)) return null;
        return switch (norm) {
            case "STOCK_US" -> AssetType.STOCK_US;
            case "ETF_US" -> AssetType.ETF_US;
            case "REIT_US" -> AssetType.REIT_US;
            default -> null;
        };
    }

    private static int verdictRank(Verdict v) {
        return switch (v) {
            case COMPRAR -> 0;
            case AGUARDAR -> 1;
            case CARO -> 2;
            case INCONCLUSIVO -> 3;
            case EVITAR -> 4;
        };
    }

    private record CachedRadar(List<RadarCandidate> candidates, Instant createdAt) {}

    @Component
    @ConfigurationProperties(prefix = "candivest.market")
    public static class RadarProperties {
        private List<String> radarUniverse = List.of();

        public List<String> getRadarUniverse() {
            return radarUniverse;
        }

        public void setRadarUniverse(List<String> radarUniverse) {
            this.radarUniverse = radarUniverse;
        }
    }
}
