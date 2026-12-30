package com.candivest.infrastructure.market;

import com.candivest.domain.model.AssetFundamentals;
import com.candivest.domain.model.AssetType;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

// Universo liquido curado de 45 ativos globais (USD) agrupados em TipoAtivo.GLOBAL.
public final class GlobalAssetUniverse {

    public record GlobalSeed(
            String ticker,
            String name,
            AssetType assetType,
            String sector,
            boolean financialSector,
            double refPriceUsd,
            double epsUsd,
            double vpaUsd,
            double dpaUsd,
            double dyPct,
            double roe,
            double divLiqEbitda,
            double dailyLiquidityUsd,
            String catalysts,
            String risks
    ) {
        public AssetFundamentals toFundamentals(String source) {
            double payout = (epsUsd > 0 && dpaUsd >= 0) ? dpaUsd / epsUsd : 0.0;
            return new AssetFundamentals(
                    ticker, name, assetType, sector, financialSector, false, true,
                    refPriceUsd, vpaUsd, epsUsd, dpaUsd, dyPct / 100.0, roe, roe,
                    divLiqEbitda, assetType == AssetType.STOCK_US ? 1.5 : 0.0, payout,
                    false, false, false, false,
                    0, 0.0, dailyLiquidityUsd, 0.0, 0.0, 0.05,
                    catalysts, risks, source, LocalDate.now().toString(), Set.of(), "USD"
            );
        }
    }

    private static final List<GlobalSeed> SEEDS = List.of(
            // 28 STOCK_US
            new GlobalSeed("AAPL", "Apple Inc.", AssetType.STOCK_US, "US Technology", false,
                    232.00, 6.75, 4.38, 1.00, 0.43, 1.45, 0.85, 11_000_000_000.0,
                    "Ecossistema Services de alta margem e recompra recorrente de acoes em USD.",
                    "Multiplo P/L elevado acima de 34x reduz margem de seguranca."),
            new GlobalSeed("MSFT", "Microsoft Corporation", AssetType.STOCK_US, "US Technology", false,
                    425.00, 12.10, 38.20, 3.32, 0.78, 0.36, -0.15, 9_500_000_000.0,
                    "Lideranca em Azure Cloud e IA corporativa com caixa liquido.",
                    "P/L elevado exige execucao forte em cloud."),
            new GlobalSeed("NVDA", "NVIDIA Corporation", AssetType.STOCK_US, "US Semiconductors", false,
                    138.00, 2.95, 2.68, 0.04, 0.03, 1.15, -0.70, 28_000_000_000.0,
                    "Lider global em GPUs para data centers e IA.",
                    "Valuation esticado (P/L > 45x) e ciclicidade de capex."),
            new GlobalSeed("GOOGL", "Alphabet Inc.", AssetType.STOCK_US, "US Technology", false,
                    192.00, 7.80, 25.40, 0.80, 0.42, 0.31, -0.65, 5_200_000_000.0,
                    "Dominio em busca, YouTube e Cloud com caixa liquido robusto.",
                    "Risco regulatorio antitruste nos EUA."),
            new GlobalSeed("AMZN", "Amazon.com Inc.", AssetType.STOCK_US, "US Consumer & Cloud", false,
                    220.00, 5.10, 24.80, 0.0, 0.0, 0.22, 0.15, 8_400_000_000.0,
                    "Crescimento acelerado em AWS e publicidade digital.",
                    "Nao paga dividendos; foco em reinvestimento."),
            new GlobalSeed("META", "Meta Platforms Inc.", AssetType.STOCK_US, "US Technology", false,
                    595.00, 21.80, 64.50, 2.00, 0.34, 0.35, -0.35, 7_600_000_000.0,
                    "Margem operacional elevada e monetizacao global de IA.",
                    "Capex alto em infraestrutura de IA."),
            new GlobalSeed("JNJ", "Johnson & Johnson", AssetType.STOCK_US, "US Healthcare", false,
                    152.00, 9.90, 29.80, 4.96, 3.26, 0.31, 0.45, 1_100_000_000.0,
                    "Dividend King com mais de 60 anos aumentando dividendos em USD.",
                    "Exposicao a litigios legais pontuais."),
            new GlobalSeed("KO", "The Coca-Cola Company", AssetType.STOCK_US, "US Consumer Staples", false,
                    63.00, 2.85, 6.20, 1.94, 3.08, 0.41, 2.00, 950_000_000.0,
                    "Marca global defensiva e Dividend King em dolar.",
                    "Crescimento organico moderado e P/L ~22x."),
            new GlobalSeed("PG", "Procter & Gamble Co.", AssetType.STOCK_US, "US Consumer Staples", false,
                    168.00, 6.80, 21.50, 4.03, 2.40, 0.31, 1.10, 1_150_000_000.0,
                    "Consumo basico resiliente com poder de preco global.",
                    "Multiplo esticado frente ao crescimento historico."),
            new GlobalSeed("JPM", "JPMorgan Chase & Co.", AssetType.STOCK_US, "US Financials", true,
                    242.00, 18.20, 114.50, 5.00, 2.07, 0.17, 0.0, 2_200_000_000.0,
                    "Maior banco dos EUA com balanco fortaleza e ROE consistente.",
                    "Sensibilidade ao ciclo de credito e spreads."),
            new GlobalSeed("V", "Visa Inc.", AssetType.STOCK_US, "US Financials", true,
                    312.00, 10.20, 19.60, 2.36, 0.76, 0.50, 0.0, 1_900_000_000.0,
                    "Rede global de pagamentos com margens acima de 65%.",
                    "Regulacao sobre tarifas de intercambio."),
            new GlobalSeed("MA", "Mastercard Incorporated", AssetType.STOCK_US, "US Financials", true,
                    524.00, 14.30, 8.20, 3.04, 0.58, 1.65, 0.0, 1_400_000_000.0,
                    "Efeito de rede global em pagamentos digitais.",
                    "Valuation premium em dolar."),
            new GlobalSeed("BRK-B", "Berkshire Hathaway Inc.", AssetType.STOCK_US, "US Conglomerate", true,
                    455.00, 22.50, 290.00, 0.0, 0.0, 0.14, 0.0, 1_800_000_000.0,
                    "Diversificacao extrema e reserva bilionaria em T-Bills.",
                    "Nao distribui dividendos; retorno via valorizacao."),
            new GlobalSeed("PEP", "PepsiCo Inc.", AssetType.STOCK_US, "US Consumer Staples", false,
                    154.00, 8.15, 14.20, 5.42, 3.52, 0.52, 2.15, 880_000_000.0,
                    "Dividend King com yield em USD proximo ao Treasury 10Y.",
                    "Pressao de volumes em snacks nos EUA."),
            new GlobalSeed("ABBV", "AbbVie Inc.", AssetType.STOCK_US, "US Healthcare", false,
                    178.00, 11.40, 3.60, 6.56, 3.69, 0.65, 2.40, 1_050_000_000.0,
                    "Crescimento forte de Skyrizi/Rinvoq e dividendos crescentes.",
                    "Alavancagem moderada pos-aquisicoes."),
            new GlobalSeed("CVX", "Chevron Corporation", AssetType.STOCK_US, "US Energy", false,
                    148.00, 11.20, 87.50, 6.52, 4.41, 0.13, 0.45, 1_200_000_000.0,
                    "Balanço conservador e yield em USD acima do Treasury 10Y.",
                    "Empresa ciclica exposta ao preco do petroleo."),
            new GlobalSeed("XOM", "Exxon Mobil Corporation", AssetType.STOCK_US, "US Energy", false,
                    112.00, 8.10, 61.20, 3.96, 3.54, 0.14, 0.35, 1_650_000_000.0,
                    "Ativos de baixo custo no Permiano e Guiana.",
                    "Exposicao ao ciclo das commodities energeticas."),
            new GlobalSeed("AVGO", "Broadcom Inc.", AssetType.STOCK_US, "US Semiconductors", false,
                    224.00, 5.20, 14.10, 2.36, 1.05, 0.25, 2.30, 5_100_000_000.0,
                    "Semicondutores de IA + software recorrente VMware.",
                    "Multiplo P/L elevado acima de 40x."),
            new GlobalSeed("COST", "Costco Wholesale Corp.", AssetType.STOCK_US, "US Consumer Staples", false,
                    928.00, 17.10, 54.00, 4.64, 0.50, 0.30, -0.35, 1_900_000_000.0,
                    "Fidelizacao acima de 90% e caixa liquido.",
                    "Valuation historicamente muito esticado."),
            new GlobalSeed("WMT", "Walmart Inc.", AssetType.STOCK_US, "US Consumer Staples", false,
                    92.00, 2.45, 11.10, 0.83, 0.90, 0.22, 1.15, 1_450_000_000.0,
                    "Escala global imbatível e avanco em e-commerce.",
                    "P/L elevado para varejo fisico."),
            new GlobalSeed("HD", "The Home Depot Inc.", AssetType.STOCK_US, "US Retail", false,
                    398.00, 15.10, 5.90, 9.00, 2.26, 0.95, 1.85, 1_250_000_000.0,
                    "Lideranca no mercado de reforma e construcao nos EUA.",
                    "Sensibilidade a juros de hipoteca."),
            new GlobalSeed("UNH", "UnitedHealth Group Inc.", AssetType.STOCK_US, "US Healthcare", false,
                    512.00, 27.60, 108.00, 8.40, 1.64, 0.24, 1.25, 2_100_000_000.0,
                    "Escala vertical em planos de saude e Optum.",
                    "Risco regulatorio e sinistralidade medica."),
            new GlobalSeed("MCD", "McDonald's Corporation", AssetType.STOCK_US, "US Consumer", false,
                    292.00, 11.70, -6.20, 7.08, 2.42, 0.48, 2.75, 920_000_000.0,
                    "Modelo de franquias com fluxo de caixa altamente previsivel.",
                    "Patrimonio liquido contabil negativo por recompras."),
            new GlobalSeed("TXN", "Texas Instruments Inc.", AssetType.STOCK_US, "US Semiconductors", false,
                    194.00, 5.30, 19.10, 5.44, 2.80, 0.30, 0.95, 980_000_000.0,
                    "Chips analogicos de longa duracao e dividendos crescentes.",
                    "Ciclo de capex temporariamente elevado."),
            new GlobalSeed("IBM", "International Business Machines", AssetType.STOCK_US, "US Technology", false,
                    224.00, 10.10, 26.80, 6.68, 2.98, 0.32, 2.45, 960_000_000.0,
                    "Transicao para nuvem hibrida e software empresarial.",
                    "Divida bruta relevante pos-aquisicoes."),
            new GlobalSeed("BAC", "Bank of America Corp.", AssetType.STOCK_US, "US Financials", true,
                    44.00, 3.25, 35.10, 1.04, 2.36, 0.10, 0.0, 1_550_000_000.0,
                    "Franquia massiva de depositos de baixo custo nos EUA.",
                    "ROE moderado e carteira de titulos longos."),
            new GlobalSeed("LLY", "Eli Lilly and Company", AssetType.STOCK_US, "US Healthcare", false,
                    782.00, 13.50, 16.40, 6.00, 0.77, 0.65, 1.50, 2_800_000_000.0,
                    "Lideranca global em tratamentos GLP-1.",
                    "Valuation extremo (P/L > 55x)."),
            new GlobalSeed("MRK", "Merck & Co. Inc.", AssetType.STOCK_US, "US Healthcare", false,
                    102.00, 7.60, 17.80, 3.24, 3.18, 0.41, 0.85, 1_100_000_000.0,
                    "P/L razoavel em USD e dividendos acima de 3%.",
                    "Concentracao de receita em Keytruda."),

            // 10 ETF_US
            new GlobalSeed("VOO", "Vanguard S&P 500 ETF", AssetType.ETF_US, "US Broad Equity", false,
                    548.00, 0.0, 0.0, 7.05, 1.29, 0.0, 0.0, 3_100_000_000.0,
                    "Exposicao diversificada as 500 maiores empresas dos EUA (taxa 0,03%).",
                    "Volatilidade tipica de renda variavel global."),
            new GlobalSeed("QQQ", "Invesco QQQ Trust (Nasdaq-100)", AssetType.ETF_US, "US Tech Index", false,
                    524.00, 0.0, 0.0, 3.05, 0.58, 0.0, 0.0, 16_000_000_000.0,
                    "Foco em lideres de tecnologia e crescimento nos EUA.",
                    "Maior concentracao setorial e volatilidade."),
            new GlobalSeed("VT", "Vanguard Total World Stock ETF", AssetType.ETF_US, "Global Equity", false,
                    118.00, 0.0, 0.0, 2.25, 1.91, 0.0, 0.0, 380_000_000.0,
                    "Diversificacao global completa em mais de 9.800 empresas.",
                    "Menor exposicao relativa a big techs que o S&P 500."),
            new GlobalSeed("SCHD", "Schwab U.S. Dividend Equity ETF", AssetType.ETF_US, "US Dividend Equity", false,
                    28.20, 0.0, 0.0, 1.00, 3.55, 0.0, 0.0, 420_000_000.0,
                    "100 pagadoras consistentes de dividendos em USD (taxa 0,06%).",
                    "Retencao de 30% na fonte para nao residentes nos EUA."),
            new GlobalSeed("IVV", "iShares Core S&P 500 ETF", AssetType.ETF_US, "US Broad Equity", false,
                    598.00, 0.0, 0.0, 7.60, 1.27, 0.0, 0.0, 3_400_000_000.0,
                    "Replica o S&P 500 com altissima liquidez e taxa de 0,03%.",
                    "Risco cambial e de mercado acionario dos EUA."),
            new GlobalSeed("VTI", "Vanguard Total Stock Market ETF", AssetType.ETF_US, "US Broad Equity", false,
                    294.00, 0.0, 0.0, 3.85, 1.31, 0.0, 0.0, 1_100_000_000.0,
                    "Todo o mercado acionario americano (large, mid e small caps).",
                    "Baixo yield de dividendos correntes."),
            new GlobalSeed("VIG", "Vanguard Dividend Appreciation ETF", AssetType.ETF_US, "US Dividend Growth", false,
                    198.00, 0.0, 0.0, 3.45, 1.74, 0.0, 0.0, 290_000_000.0,
                    "Empresas com 10+ anos consecutivos de alta de dividendos.",
                    "Yield corrente menor que ETFs de dividendos altos."),
            new GlobalSeed("JEPI", "JPMorgan Equity Premium Income ETF", AssetType.ETF_US, "US Income", false,
                    58.00, 0.0, 0.0, 4.30, 7.41, 0.0, 0.0, 210_000_000.0,
                    "Renda mensal elevada em USD via covered calls defensivas.",
                    "Teto de valorizacao em fortes ralis de bolsa."),
            new GlobalSeed("SGOV", "iShares 0-3 Month Treasury Bond ETF", AssetType.ETF_US, "US Treasuries", false,
                    100.40, 0.0, 0.0, 4.65, 4.63, 0.0, 0.0, 950_000_000.0,
                    "Caixa soberano em dolar com baixissima volatilidade.",
                    "Rendimento acompanha cortes do Fed."),
            new GlobalSeed("BND", "Vanguard Total Bond Market ETF", AssetType.ETF_US, "US Bonds", false,
                    72.80, 0.0, 0.0, 2.72, 3.74, 0.0, 0.0, 480_000_000.0,
                    "Renda fixa investment grade diversificada nos EUA.",
                    "Sensibilidade a abertura de juros longos."),

            // 7 REIT_US
            new GlobalSeed("O", "Realty Income Corporation", AssetType.REIT_US, "US REIT Retail", false,
                    55.50, 1.35, 45.20, 3.17, 5.71, 0.04, 5.40, 260_000_000.0,
                    "Dividendos mensais em dolar com mais de 15.000 imoveis triple-net.",
                    "Sensibilidade a juros longos do Treasury 10Y."),
            new GlobalSeed("VNQ", "Vanguard Real Estate ETF (REITs)", AssetType.REIT_US, "US REIT Index", false,
                    90.00, 0.0, 82.00, 3.62, 4.02, 0.0, 5.10, 490_000_000.0,
                    "Ampla cesta de REITs americanos com liquidez institucional.",
                    "Exposicao a escritorios e varejo em transicao."),
            new GlobalSeed("AMT", "American Tower Corporation", AssetType.REIT_US, "US REIT Infra", false,
                    195.00, 6.20, 11.50, 6.48, 3.32, 0.55, 5.00, 420_000_000.0,
                    "Torres de telecomunicacao globais com contratos de longo prazo.",
                    "Alavancagem relevante e yield abaixo do Treasury."),
            new GlobalSeed("PLD", "Prologis Inc.", AssetType.REIT_US, "US REIT Logistics", false,
                    112.00, 3.60, 58.00, 3.84, 3.43, 0.07, 4.80, 380_000_000.0,
                    "Maior REIT de galpoes logisticos do mundo.",
                    "Multiplo P/VP ~1,9x e yield abaixo de 4,2%."),
            new GlobalSeed("VICI", "VICI Properties Inc.", AssetType.REIT_US, "US REIT Experiential", false,
                    30.50, 2.60, 24.80, 1.73, 5.67, 0.10, 5.40, 210_000_000.0,
                    "Contratos triple-net indexados a inflacao e spread positivo vs Treasury.",
                    "Concentracao em grandes operadores de cassinos/lazer."),
            new GlobalSeed("STAG", "STAG Industrial Inc.", AssetType.REIT_US, "US REIT Logistics", false,
                    35.80, 1.25, 22.10, 1.48, 4.13, 0.06, 5.00, 85_000_000.0,
                    "Galpoes industriais com pagamento mensal em dolar.",
                    "Spread curto frente ao Treasury 10Y."),
            new GlobalSeed("MAIN", "Main Street Capital Corp.", AssetType.REIT_US, "US BDC Income", true,
                    56.00, 4.10, 30.60, 4.14, 7.39, 0.15, 0.0, 45_000_000.0,
                    "Pagamento mensal + extras em USD com historico forte de credito.",
                    "Negocia com agio relevante sobre valor patrimonial.")
    );

    private static final Map<String, GlobalSeed> BY_TICKER = new LinkedHashMap<>();

    static {
        for (GlobalSeed s : SEEDS) {
            BY_TICKER.put(s.ticker(), s);
        }
    }

    private GlobalAssetUniverse() {}

    public static List<GlobalSeed> all() {
        return SEEDS;
    }

    public static Optional<GlobalSeed> find(String ticker) {
        if (ticker == null || ticker.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(BY_TICKER.get(ticker.trim().toUpperCase(Locale.ROOT)));
    }

    public static boolean contains(String ticker) {
        return find(ticker).isPresent();
    }
}
