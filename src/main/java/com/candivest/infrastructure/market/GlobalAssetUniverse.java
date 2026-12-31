package com.candivest.infrastructure.market;

import com.candivest.domain.model.AssetFundamentals;
import com.candivest.domain.model.AssetType;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

// Universo liquido curado de 300+ ativos globais (USD) organizados por sub-classe (STOCK_US, ETF_US, REIT_US) e tags.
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
            String risks,
            Set<String> tags
    ) {
        public GlobalSeed {
            tags = tags == null ? Set.of() : Set.copyOf(tags);
        }

        public String subClasse() {
            return assetType.name();
        }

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

    private static GlobalSeed stock(
            String ticker, String name, String sector, boolean fin,
            double price, double eps, double vpa, double dpa, double roe, double divEbitda, double liqMi,
            String catalysts, String risks, String... extraTags
    ) {
        double dyPct = (price > 0 && dpa > 0) ? Math.round((dpa / price) * 10000.0) / 100.0 : 0.0;
        Set<String> tags = new LinkedHashSet<>();
        tags.add("STOCK_US");
        if (dyPct >= 2.50) {
            tags.add("DIVIDENDOS_USD");
        }
        for (String t : extraTags) {
            if (t != null && !t.isBlank()) {
                tags.add(t.trim().toUpperCase(Locale.ROOT));
            }
        }
        return new GlobalSeed(
                ticker, name, AssetType.STOCK_US, sector, fin,
                price, eps, vpa, dpa, dyPct, roe, divEbitda, liqMi * 1_000_000.0,
                catalysts, risks, tags
        );
    }

    private static GlobalSeed etf(
            String ticker, String name, String sector,
            double price, double dpa, double liqMi,
            String catalysts, String risks, String... extraTags
    ) {
        double dyPct = (price > 0 && dpa > 0) ? Math.round((dpa / price) * 10000.0) / 100.0 : 0.0;
        Set<String> tags = new LinkedHashSet<>();
        tags.add("ETF_US");
        if (dyPct >= 2.80) {
            tags.add("DIVIDENDOS_USD");
        }
        for (String t : extraTags) {
            if (t != null && !t.isBlank()) {
                tags.add(t.trim().toUpperCase(Locale.ROOT));
            }
        }
        return new GlobalSeed(
                ticker, name, AssetType.ETF_US, sector, false,
                price, 0.0, 0.0, dpa, dyPct, 0.0, 0.0, liqMi * 1_000_000.0,
                catalysts, risks, tags
        );
    }

    private static GlobalSeed reit(
            String ticker, String name, String sector, boolean fin,
            double price, double eps, double vpa, double dpa, double roe, double divEbitda, double liqMi,
            String catalysts, String risks, String... extraTags
    ) {
        double dyPct = (price > 0 && dpa > 0) ? Math.round((dpa / price) * 10000.0) / 100.0 : 0.0;
        Set<String> tags = new LinkedHashSet<>();
        tags.add("REIT_US");
        if (dyPct >= 3.00) {
            tags.add("DIVIDENDOS_USD");
        }
        for (String t : extraTags) {
            if (t != null && !t.isBlank()) {
                tags.add(t.trim().toUpperCase(Locale.ROOT));
            }
        }
        return new GlobalSeed(
                ticker, name, AssetType.REIT_US, sector, fin,
                price, eps, vpa, dpa, dyPct, roe, divEbitda, liqMi * 1_000_000.0,
                catalysts, risks, tags
        );
    }

    private static List<GlobalSeed> buildUniverse() {
        List<GlobalSeed> list = new ArrayList<>(320);

        // =====================================================================
        // 1. STOCK_US — Tecnologia & IA (38)
        // =====================================================================
        list.add(stock("AAPL", "Apple Inc.", "Tecnologia & IA", false,
                232.00, 6.75, 4.38, 1.00, 1.45, 0.85, 11000,
                "Ecossistema Services de alta margem e recompra recorrente de acoes em USD.",
                "Multiplo P/L elevado acima de 34x reduz margem de seguranca.", "BIG_TECH"));
        list.add(stock("MSFT", "Microsoft Corporation", "Tecnologia & IA", false,
                425.00, 12.10, 38.20, 3.32, 0.36, -0.15, 9500,
                "Lideranca em Azure Cloud e IA corporativa com caixa liquido.",
                "P/L elevado exige execucao forte em cloud.", "BIG_TECH"));
        list.add(stock("GOOGL", "Alphabet Inc.", "Tecnologia & IA", false,
                192.00, 7.80, 25.40, 0.80, 0.31, -0.65, 5200,
                "Dominio em busca, YouTube e Cloud com caixa liquido robusto.",
                "Risco regulatorio antitruste nos EUA.", "BIG_TECH"));
        list.add(stock("META", "Meta Platforms Inc.", "Tecnologia & IA", false,
                595.00, 21.80, 64.50, 2.00, 0.35, -0.35, 7600,
                "Margem operacional elevada e monetizacao global de IA.",
                "Capex alto em infraestrutura de IA.", "BIG_TECH"));
        list.add(stock("ORCL", "Oracle Corporation", "Tecnologia & IA", false,
                172.00, 5.95, 4.60, 1.60, 0.85, 3.10, 1800,
                "Crescimento acelerado em OCI para cargas de IA e bancos de dados.",
                "Endividamento elevado pos-aquisicoes e capex de data centers.", "BIG_TECH"));
        list.add(stock("CRM", "Salesforce Inc.", "Tecnologia & IA", false,
                325.00, 9.80, 61.00, 1.60, 0.16, -0.40, 1650,
                "Lider global em CRM corporativo e agentes autonomos de IA.",
                "Desaceleracao de licencas em ciclos de TI mais cautelosos.", "BIG_TECH"));
        list.add(stock("ADBE", "Adobe Inc.", "Tecnologia & IA", false,
                455.00, 18.20, 34.00, 0.0, 0.42, -0.30, 1450,
                "Receita recorrente de alta margem em Creative Cloud e Document Cloud.",
                "Competicao emergente em ferramentas generativas de imagem e video.", "BIG_TECH"));
        list.add(stock("IBM", "International Business Machines", "Tecnologia & IA", false,
                224.00, 10.10, 26.80, 6.68, 0.32, 2.45, 960,
                "Transicao para nuvem hibrida, Red Hat e software empresarial com dividendos solidos.",
                "Divida bruta relevante pos-aquisicoes.", "DIVIDENDOS_USD", "DIVIDEND_ARISTOCRAT"));
        list.add(stock("ACN", "Accenture plc", "Tecnologia & IA", false,
                352.00, 12.40, 44.50, 5.92, 0.27, -0.35, 920,
                "Consultoria global lider em transformacao digital e projetos de IA.",
                "Sensivel a ciclos de orcamento corporativo de TI."));
        list.add(stock("CSCO", "Cisco Systems Inc.", "Tecnologia & IA", false,
                59.00, 3.55, 11.40, 1.60, 0.28, 0.70, 1100,
                "Infraestrutura de redes, ciberseguranca Splunk e dividendos crescentes em USD.",
                "Crescimento organico moderado em hardware tradicional.", "DIVIDENDOS_USD"));
        list.add(stock("INTU", "Intuit Inc.", "Tecnologia & IA", false,
                630.00, 18.90, 67.00, 4.16, 0.26, 0.55, 890,
                "Ecossistema dominante em software fiscal e financeiro para PMEs nos EUA.",
                "Multiplo elevado exige expansao continua de receita.", "BIG_TECH"));
        list.add(stock("NOW", "ServiceNow Inc.", "Tecnologia & IA", false,
                1040.00, 14.20, 45.00, 0.0, 0.24, -0.90, 1300,
                "Plataforma lider de automacao de fluxos corporativos com IA embarcada.",
                "Valuation premium acima de 70x lucro.", "BIG_TECH"));
        list.add(stock("PLTR", "Palantir Technologies Inc.", "Tecnologia & IA", false,
                75.00, 0.42, 2.10, 0.0, 0.16, -2.50, 4800,
                "Adocao acelerada da plataforma AIP em defesa e empresas comerciais.",
                "Valuation extremamente esticado sujeito a forte volatilidade.", "BIG_TECH"));
        list.add(stock("PANW", "Palo Alto Networks Inc.", "Tecnologia & IA", false,
                188.00, 3.30, 8.20, 0.0, 0.32, -1.10, 1250,
                "Consolidacao de plataformas em ciberseguranca corporativa global.",
                "Multiplo P/L elevado acima de 50x.", "BIG_TECH"));
        list.add(stock("CRWD", "CrowdStrike Holdings Inc.", "Tecnologia & IA", false,
                355.00, 3.90, 12.10, 0.0, 0.22, -1.40, 1150,
                "Lideranca em protecao de endpoints em nuvem com alta retencao.",
                "Valuation exigente e alta exigencia operacional.", "BIG_TECH"));
        list.add(stock("SNPS", "Synopsys Inc.", "Tecnologia & IA", false,
                510.00, 13.40, 56.00, 0.0, 0.21, -0.60, 620,
                "Duopolio global em software EDA essencial para design de chips de IA.",
                "Multiplo alto e integracao de aquisicoes de grande porte.", "BIG_TECH"));
        list.add(stock("CDNS", "Cadence Design Systems Inc.", "Tecnologia & IA", false,
                302.00, 6.10, 16.50, 0.0, 0.30, -0.45, 580,
                "Software critico de projeto de semicondutores com margens elevadas.",
                "Valuation acima de 45x lucro.", "BIG_TECH"));
        list.add(stock("FTNT", "Fortinet Inc.", "Tecnologia & IA", false,
                96.00, 2.25, 1.80, 0.0, 0.72, -1.20, 640,
                "Forte geracao de caixa livre e margens em firewalls e SASE.",
                "Ciclo de renovacao de hardware de rede."));
        list.add(stock("ANET", "Arista Networks Inc.", "Tecnologia & IA", false,
                112.00, 2.28, 7.60, 0.0, 0.31, -2.10, 1200,
                "Switches de altissima velocidade para clusters de IA em hyperscalers.",
                "Concentracao de receita em grandes clientes de cloud.", "BIG_TECH"));
        list.add(stock("DELL", "Dell Technologies Inc.", "Tecnologia & IA", false,
                118.00, 7.80, 3.20, 1.78, 0.45, 1.95, 790,
                "Demanda aquecida por servidores otimizados para IA e fluxo de caixa forte.",
                "Margens menores em hardware de PCs e servidores."));
        list.add(stock("HPQ", "HP Inc.", "Tecnologia & IA", false,
                34.00, 3.45, 1.80, 1.15, 0.38, 1.65, 290,
                "P/L descontado, forte geracao de caixa e dividendos acima de 3% em USD.",
                "Mercado maduro de impressoes e PCs.", "DIVIDENDOS_USD"));
        list.add(stock("HPE", "Hewlett Packard Enterprise Co.", "Tecnologia & IA", false,
                21.50, 1.95, 17.50, 0.52, 0.12, 1.40, 260,
                "Transicao para servicos de nuvem hibrida e infraestrutura de IA.",
                "Concorrencia intensa em servidores corporativos."));
        list.add(stock("MSI", "Motorola Solutions Inc.", "Tecnologia & IA", false,
                468.00, 13.60, 10.50, 4.36, 0.85, 1.65, 310,
                "Contratos governamentais de longo prazo em comunicacao critica e video.",
                "Multiplo P/L acima de 32x."));
        list.add(stock("ADSK", "Autodesk Inc.", "Tecnologia & IA", false,
                298.00, 8.30, 12.10, 0.0, 0.52, 0.25, 420,
                "Software padrao global em engenharia, arquitetura e manufatura.",
                "Sensivel a ciclos de construcao comercial."));
        list.add(stock("WDAY", "Workday Inc.", "Tecnologia & IA", false,
                262.00, 7.10, 33.00, 0.0, 0.18, -0.80, 520,
                "Software SaaS lider em RH e gestao financeira corporativa.",
                "Desaceleracao gradual de novos contratos enterprise."));
        list.add(stock("TEAM", "Atlassian Corporation", "Tecnologia & IA", false,
                245.00, 3.20, 4.80, 0.0, 0.25, -0.75, 490,
                "Ferramentas indispensaveis de colaboracao de software (Jira/Confluence).",
                "Valuation elevado sobre lucros GAAP."));
        list.add(stock("DDOG", "Datadog Inc.", "Tecnologia & IA", false,
                148.00, 1.85, 8.40, 0.0, 0.18, -2.10, 620,
                "Observabilidade em nuvem com alto crescimento e caixa liquido.",
                "Multiplo muito alto e competicao de hyperscalers.", "BIG_TECH"));
        list.add(stock("ZS", "Zscaler Inc.", "Tecnologia & IA", false,
                190.00, 3.15, 9.50, 0.0, 0.22, -1.60, 390,
                "Arquitetura Zero Trust lider em seguranca corporativa em nuvem.",
                "Valuation exigente frente ao crescimento."));
        list.add(stock("SNOW", "Snowflake Inc.", "Tecnologia & IA", false,
                162.00, 0.90, 11.20, 0.0, 0.08, -2.80, 780,
                "Plataforma de dados em nuvem preparada para workloads de IA.",
                "Lucratividade GAAP ainda baixa e multiplo muito esticado.", "BIG_TECH"));
        list.add(stock("NET", "Cloudflare Inc.", "Tecnologia & IA", false,
                110.00, 0.78, 3.10, 0.0, 0.16, -0.95, 460,
                "Rede global de edge computing, CDN e seguranca web em expansao.",
                "Multiplo P/L muito elevado.", "BIG_TECH"));
        list.add(stock("ROP", "Roper Technologies Inc.", "Tecnologia & IA", false,
                535.00, 18.40, 172.00, 3.30, 0.13, 2.50, 280,
                "Conglomerado de softwares verticais de nicho com fluxo de caixa estavel.",
                "Crescimento dependente de disciplina em M&A."));
        list.add(stock("FICO", "Fair Isaac Corporation", "Tecnologia & IA", false,
                2010.00, 24.50, -18.00, 0.0, 0.85, 2.10, 320,
                "Poder de precificacao extremo no padrao de score de credito dos EUA.",
                "Valuation muito esticado (>80x lucro)."));
        list.add(stock("IT", "Gartner Inc.", "Tecnologia & IA", false,
                495.00, 12.60, 15.00, 0.0, 0.75, 1.35, 240,
                "Pesquisa e consultoria de TI com alta retencao de assinaturas.",
                "Multiplo elevado (~39x lucro)."));
        list.add(stock("CTSH", "Cognizant Technology Solutions", "Tecnologia & IA", false,
                78.00, 4.70, 28.50, 1.20, 0.17, -0.45, 310,
                "P/L razoavel em servicos globais de TI com balanco solido.",
                "Competicao de consultorias indianas e pressao salarial."));
        list.add(stock("FIS", "Fidelity National Information Services", "Tecnologia & IA", false,
                82.00, 5.20, 29.80, 1.44, 0.16, 2.40, 330,
                "Infraestrutura bancaria e de mercados de capitais com receita recorrente.",
                "Historico de reestruturacao pos-desinvestimento."));
        list.add(stock("FISV", "Fiserv Inc.", "Tecnologia & IA", false,
                208.00, 8.85, 49.00, 0.0, 0.18, 2.35, 650,
                "Crescimento consistente em pagamentos (Clover) e tecnologia bancaria.",
                "Concorrencia em adquirência e fintechs."));
        list.add(stock("PAYX", "Paychex Inc.", "Tecnologia & IA", false,
                142.00, 4.95, 11.20, 3.92, 0.44, -0.40, 290,
                "Folha de pagamento para PMEs com ROE > 40% e dividendos crescentes.",
                "Sensivel ao nivel de emprego nos EUA.", "DIVIDENDOS_USD"));
        list.add(stock("ADP", "Automatic Data Processing Inc.", "Tecnologia & IA", false,
                294.00, 9.85, 12.60, 6.16, 0.76, -0.10, 560,
                "Dividend King de servicos de RH e folha com balanco impecavel.",
                "Multiplo P/L proximo de 30x.", "DIVIDENDOS_USD", "DIVIDEND_KING"));

        // =====================================================================
        // 2. STOCK_US — Semicondutores & IA (20)
        // =====================================================================
        list.add(stock("NVDA", "NVIDIA Corporation", "Semicondutores & IA", false,
                138.00, 2.95, 2.68, 0.04, 1.15, -0.70, 28000,
                "Lider global em GPUs para data centers e IA.",
                "Valuation esticado (P/L > 45x) e ciclicidade de capex.", "BIG_TECH"));
        list.add(stock("AVGO", "Broadcom Inc.", "Semicondutores & IA", false,
                224.00, 5.20, 14.10, 2.36, 0.25, 2.30, 5100,
                "Semicondutores de IA + software recorrente VMware.",
                "Multiplo P/L elevado acima de 40x.", "BIG_TECH"));
        list.add(stock("TSM", "Taiwan Semiconductor Mfg. (ADR)", "Semicondutores & IA", false,
                198.00, 7.15, 24.80, 2.48, 0.29, -0.55, 3200,
                "Fundicao lider absoluta em nos avancados de chips para IA e smartphones.",
                "Risco geopolitico no Estreito de Taiwan.", "BIG_TECH"));
        list.add(stock("AMD", "Advanced Micro Devices Inc.", "Semicondutores & IA", false,
                126.00, 3.45, 35.20, 0.0, 0.14, -0.45, 5800,
                "Ganho de share em CPUs de servidores EPYC e aceleradores MI300.",
                "Competicao intensa contra NVIDIA em IA.", "BIG_TECH"));
        list.add(stock("QCOM", "QUALCOMM Incorporated", "Semicondutores & IA", false,
                158.00, 10.60, 23.40, 3.40, 0.42, 0.15, 1350,
                "P/L moderado, licenciamento de patentes 5G e expansao em automotivo/PCs IA.",
                "Exposicao a demanda chinesa de smartphones e dependencia da Apple.", "BIG_TECH"));
        list.add(stock("TXN", "Texas Instruments Inc.", "Semicondutores & IA", false,
                194.00, 5.30, 19.10, 5.44, 0.30, 0.95, 980,
                "Chips analogicos de longa duracao e dividendos crescentes em dolar.",
                "Ciclo de capex temporariamente elevado.", "DIVIDENDOS_USD"));
        list.add(stock("AMAT", "Applied Materials Inc.", "Semicondutores & IA", false,
                168.00, 8.85, 22.90, 1.60, 0.39, -0.35, 1150,
                "Principal fornecedora de equipamentos para fabricacao de semicondutores.",
                "Restricoes de exportacao para a China e ciclo de capex.", "BIG_TECH"));
        list.add(stock("LRCX", "Lam Research Corporation", "Semicondutores & IA", false,
                74.00, 3.40, 6.80, 0.92, 0.48, -0.20, 780,
                "Equipamentos criticos de gravacao e deposicao para memorias HBM.",
                "Ciclicidade de gastos em fabricas de memoria."));
        list.add(stock("KLAC", "KLA Corporation", "Semicondutores & IA", false,
                645.00, 26.80, 26.50, 6.80, 0.85, 0.45, 690,
                "Lider em inspecao e controle de processos de chips com margens de software.",
                "Exposicao a investimentos ciclicos de fundicoes."));
        list.add(stock("ADI", "Analog Devices Inc.", "Semicondutores & IA", false,
                216.00, 6.85, 71.00, 3.68, 0.14, 1.35, 740,
                "Portfolio analogico diversificado em industria, automotivo e comunicacoes.",
                "Recuperacao gradual de estoques industriais."));
        list.add(stock("MU", "Micron Technology Inc.", "Semicondutores & IA", false,
                92.00, 5.90, 41.20, 0.46, 0.15, 0.65, 2100,
                "Forte demanda por memoria HBM3E para data centers de IA.",
                "Historico de alta ciclicidade em precos de DRAM/NAND.", "BIG_TECH"));
        list.add(stock("NXPI", "NXP Semiconductors N.V.", "Semicondutores & IA", false,
                214.00, 12.80, 36.20, 4.06, 0.34, 1.55, 610,
                "Lider em semicondutores automotivos e microcontroladores industriais.",
                "Desaceleracao temporaria na producao automotiva europeia."));
        list.add(stock("MRVL", "Marvell Technology Inc.", "Semicondutores & IA", false,
                114.00, 2.35, 16.40, 0.24, 0.14, 1.75, 1450,
                "Chips customizados (ASICs) e interconexao optica para data centers de IA.",
                "Valuation elevado sobre lucros atuais.", "BIG_TECH"));
        list.add(stock("MCHP", "Microchip Technology Inc.", "Semicondutores & IA", false,
                58.00, 2.15, 11.80, 1.82, 0.18, 2.55, 420,
                "Microcontroladores diversificados com foco em retorno de caixa via dividendos.",
                "Ciclo prolongado de ajuste de estoques.", "DIVIDENDOS_USD"));
        list.add(stock("ON", "ON Semiconductor Corp.", "Semicondutores & IA", false,
                65.00, 4.10, 20.50, 0.0, 0.21, 0.45, 510,
                "Chips de potencia em carboneto de silicio (SiC) para veiculos eletricos.",
                "Volatilidade na demanda global de EVs."));
        list.add(stock("MPWR", "Monolithic Power Systems Inc.", "Semicondutores & IA", false,
                615.00, 14.50, 46.00, 5.00, 0.31, -1.80, 440,
                "Solucoes de gerenciamento de energia de alta eficiencia para servidores IA.",
                "Multiplo P/L elevado acima de 40x."));
        list.add(stock("TER", "Teradyne Inc.", "Semicondutores & IA", false,
                128.00, 3.45, 17.20, 0.48, 0.19, -0.80, 280,
                "Testadores automatizados de chips e robotica colaborativa.",
                "Ciclicidade de testes de semicondutores."));
        list.add(stock("SWKS", "Skyworks Solutions Inc.", "Semicondutores & IA", false,
                89.00, 5.80, 39.20, 2.80, 0.15, -0.25, 220,
                "P/L moderado, caixa liquido e dividendos acima de 3% em USD.",
                "Alta concentracao de receita na Apple.", "DIVIDENDOS_USD"));
        list.add(stock("ARM", "Arm Holdings plc (ADR)", "Semicondutores & IA", false,
                132.00, 1.55, 5.60, 0.0, 0.24, -1.90, 1400,
                "Arquitetura de CPUs padrao em smartphones e expansao em servidores de IA.",
                "Multiplo extremamente elevado (>80x lucro).", "BIG_TECH"));
        list.add(stock("INTC", "Intel Corporation", "Semicondutores & IA", false,
                21.00, 0.45, 23.20, 0.0, 0.03, 2.90, 1800,
                "Apoio estatal do CHIPS Act para reestruturacao de fundicao nos EUA.",
                "Perda de share em CPUs, margens pressionadas e capex pesado."));

        // =====================================================================
        // 3. STOCK_US — Financeiro (34)
        // =====================================================================
        list.add(stock("JPM", "JPMorgan Chase & Co.", "Financeiro", true,
                242.00, 18.20, 114.50, 5.00, 0.17, 0.0, 2200,
                "Maior banco dos EUA com balanco fortaleza e ROE consistente.",
                "Sensibilidade ao ciclo de credito e spreads."));
        list.add(stock("V", "Visa Inc.", "Financeiro", true,
                312.00, 10.20, 19.60, 2.36, 0.50, 0.0, 1900,
                "Rede global de pagamentos com margens acima de 65%.",
                "Regulacao sobre tarifas de intercambio."));
        list.add(stock("MA", "Mastercard Incorporated", "Financeiro", true,
                524.00, 14.30, 8.20, 3.04, 1.65, 0.0, 1400,
                "Efeito de rede global em pagamentos digitais.",
                "Valuation premium em dolar."));
        list.add(stock("BRK-B", "Berkshire Hathaway Inc.", "Financeiro", true,
                455.00, 22.50, 290.00, 0.0, 0.14, 0.0, 1800,
                "Diversificacao extrema e reserva bilionaria em T-Bills.",
                "Nao distribui dividendos; retorno via valorizacao."));
        list.add(stock("BAC", "Bank of America Corp.", "Financeiro", true,
                44.00, 3.25, 35.10, 1.04, 0.10, 0.0, 1550,
                "Franquia massiva de depositos de baixo custo nos EUA.",
                "ROE moderado e carteira de titulos longos."));
        list.add(stock("WFC", "Wells Fargo & Company", "Financeiro", true,
                71.00, 5.45, 48.20, 1.60, 0.12, 0.0, 1100,
                "Eficiencia operacional em melhora e recompras robustas de acoes.",
                "Restricoes regulatorias de teto de ativos ainda monitoradas."));
        list.add(stock("GS", "The Goldman Sachs Group Inc.", "Financeiro", true,
                575.00, 39.50, 336.00, 12.00, 0.13, 0.0, 1250,
                "Lider global em banco de investimento, M&A e gestao de fortunas.",
                "Receitas volateis ligadas a ciclos de mercado de capitais."));
        list.add(stock("MS", "Morgan Stanley", "Financeiro", true,
                126.00, 7.65, 58.20, 3.70, 0.14, 0.0, 880,
                "Receita recorrente crescente em Wealth Management e dividendos ~3%.",
                "Exposicao ao ciclo de mercados de capitais.", "DIVIDENDOS_USD"));
        list.add(stock("BLK", "BlackRock Inc.", "Financeiro", true,
                1025.00, 43.20, 265.00, 20.40, 0.16, 0.0, 720,
                "Maior gestora do mundo (iShares + Aladdin) com escala inigualavel.",
                "Receita de taxas varia conforme valor de mercado dos ativos."));
        list.add(stock("SCHW", "The Charles Schwab Corporation", "Financeiro", true,
                76.00, 3.45, 22.80, 1.00, 0.15, 0.0, 640,
                "Plataforma lider de corretagem e custodia de varejo nos EUA.",
                "Sensivel a movimentacao de caixa de clientes e taxas de juros."));
        list.add(stock("C", "Citigroup Inc.", "Financeiro", true,
                70.00, 6.20, 99.50, 2.24, 0.07, 0.0, 920,
                "Negocia abaixo do valor patrimonial (P/VP ~0,7x) com foco em servicos globais.",
                "ROE historicamente inferior aos grandes pares americanos.", "DIVIDENDOS_USD"));
        list.add(stock("AXP", "American Express Company", "Financeiro", true,
                298.00, 13.80, 42.50, 2.80, 0.34, 0.0, 850,
                "Base de clientes premium com forte crescimento em tarifas e volume.",
                "Exposicao direta ao risco de credito ao consumidor."));
        list.add(stock("SPGI", "S&P Global Inc.", "Financeiro", true,
                498.00, 15.60, 108.00, 3.64, 0.15, 0.0, 590,
                "Oligopolio em ratings de credito, indices S&P e dados financeiros.",
                "Emissoes de divida corporativa variam com juros globais."));
        list.add(stock("MCO", "Moody's Corporation", "Financeiro", true,
                476.00, 12.90, 21.40, 3.40, 0.56, 0.0, 380,
                "Forte poder de precificacao em ratings de credito e analytics.",
                "Multiplo P/L acima de 35x."));
        list.add(stock("CME", "CME Group Inc.", "Financeiro", true,
                232.00, 10.20, 76.00, 9.80, 0.14, 0.0, 440,
                "Maior bolsa de derivativos do mundo; paga dividendos ordinarios + especiais.",
                "Volumes de negociacao variam com volatilidade macro.", "DIVIDENDOS_USD"));
        list.add(stock("ICE", "Intercontinental Exchange Inc.", "Financeiro", true,
                150.00, 6.05, 48.00, 1.80, 0.13, 0.0, 420,
                "Dona da NYSE e plataformas de energia, renda fixa e hipotecas.",
                "Alavancagem moderada apos aquisicao em tecnologia hipotecaria."));
        list.add(stock("CB", "Chubb Limited", "Financeiro", true,
                276.00, 22.80, 158.00, 3.64, 0.15, 0.0, 490,
                "Seguradora global de altissima disciplina de subscricao e dividendos crescentes.",
                "Exposicao a eventos climaticos catastroficos."));
        list.add(stock("PGR", "The Progressive Corporation", "Financeiro", true,
                244.00, 13.40, 42.00, 4.90, 0.32, 0.0, 710,
                "Lider em seguro automotivo com precificacao baseada em telemetria.",
                "Inflacao de custos de reparo de veiculos."));
        list.add(stock("TRV", "The Travelers Companies Inc.", "Financeiro", true,
                242.00, 19.60, 121.00, 4.20, 0.17, 0.0, 360,
                "Seguradora comercial solida com P/L atrativo e gestao conservadora.",
                "Sinistros climaticos sazonais nos EUA."));
        list.add(stock("AFL", "Aflac Incorporated", "Financeiro", true,
                103.00, 6.85, 44.50, 2.32, 0.16, 0.0, 260,
                "Dividend Aristocrat em seguros suplementares nos EUA e Japao.",
                "Exposicao cambial ao iene japones.", "DIVIDEND_ARISTOCRAT"));
        list.add(stock("ALL", "The Allstate Corporation", "Financeiro", true,
                194.00, 16.40, 74.00, 3.68, 0.22, 0.0, 310,
                "Forte recuperacao de margens em seguros residenciais e auto.",
                "Volatilidade de sinistros por catastrofes naturais."));
        list.add(stock("MET", "MetLife Inc.", "Financeiro", true,
                82.00, 8.40, 42.00, 2.18, 0.19, 0.0, 310,
                "P/L abaixo de 10x com geracao de caixa robusta e dividendos ~2,7%.",
                "Sensibilidade da carteira de investimentos a juros e credito.", "DIVIDENDOS_USD"));
        list.add(stock("PRU", "Prudential Financial Inc.", "Financeiro", true,
                119.00, 13.10, 84.00, 5.20, 0.15, 0.0, 280,
                "Yield acima de 4,3% em USD e multiplo P/L descontado.",
                "Exposicao a mercado de previdencia e juros longos.", "DIVIDENDOS_USD"));
        list.add(stock("AIG", "American International Group", "Financeiro", true,
                73.00, 5.60, 69.50, 1.60, 0.10, 0.0, 290,
                "Reestruturacao concluida com foco em seguros comerciais rentaveis.",
                "ROE ainda em convergencia para pares premium."));
        list.add(stock("MMC", "Marsh & McLennan Companies", "Financeiro", true,
                214.00, 8.85, 27.50, 3.26, 0.32, 0.0, 410,
                "Maior corretora de seguros e consultoria de riscos do mundo.",
                "Crescimento moderado de premios em ciclo de seguros."));
        list.add(stock("AON", "Aon plc", "Financeiro", true,
                358.00, 15.60, 28.00, 2.70, 0.50, 0.0, 340,
                "Modelo asset-light com margens altas em corretagem de riscos.",
                "Integracao de aquisicoes no segmento middle-market."));
        list.add(stock("USB", "U.S. Bancorp", "Financeiro", true,
                48.50, 3.95, 34.00, 2.00, 0.12, 0.0, 420,
                "Grande banco regional americano com yield acima de 4% em dolar.",
                "Pressao de custo de depositos em juros elevados.", "DIVIDENDOS_USD"));
        list.add(stock("PNC", "PNC Financial Services Group", "Financeiro", true,
                193.00, 13.80, 126.00, 6.40, 0.11, 0.0, 350,
                "Banco regional diversificado com solido historico de credito e DY > 3,3%.",
                "Exposicao ao credito imobiliario comercial nos EUA.", "DIVIDENDOS_USD"));
        list.add(stock("TFC", "Truist Financial Corporation", "Financeiro", true,
                44.00, 3.65, 45.20, 2.08, 0.09, 0.0, 340,
                "Yield atrativo acima de 4,7% em USD e capital reforcado.",
                "ROE abaixo de 10% exige disciplina de despesas.", "DIVIDENDOS_USD"));
        list.add(stock("COF", "Capital One Financial Corp.", "Financeiro", true,
                178.00, 14.50, 158.00, 2.40, 0.10, 0.0, 480,
                "Escala em cartoes de credito e sinergias potenciais com rede Discover.",
                "Inadimplencia de consumo sensivel ao mercado de trabalho."));
        list.add(stock("BK", "Bank of New York Mellon Corp.", "Financeiro", true,
                77.00, 5.95, 51.00, 1.88, 0.12, 0.0, 310,
                "Maior banco custodiante global com receitas baseadas em taxas.",
                "Menor alavancagem operacional em cenarios de juros muito baixos."));
        list.add(stock("STT", "State Street Corporation", "Financeiro", true,
                97.00, 8.35, 76.00, 3.04, 0.11, 0.0, 240,
                "Custodia institucional e gestao de ETFs SPDR com DY > 3,1%.",
                "Pressao competitiva em taxas de fundos passivos.", "DIVIDENDOS_USD"));
        list.add(stock("KKR", "KKR & Co. Inc.", "Financeiro", true,
                150.00, 4.95, 28.00, 0.70, 0.18, 0.0, 580,
                "Gestora lider de ativos alternativos (private equity, credito e infra).",
                "Multiplo elevado e sensibilidade a saidas de private equity."));
        list.add(stock("AMP", "Ameriprise Financial Inc.", "Financeiro", true,
                532.00, 35.20, 55.00, 5.92, 0.62, 0.0, 270,
                "ROE excepcional acima de 50% em gestao de patrimonio e previdencia.",
                "Sensibilidade ao desempenho dos mercados acionarios."));

        // =====================================================================
        // 4. STOCK_US — Saude (30)
        // =====================================================================
        list.add(stock("LLY", "Eli Lilly and Company", "Saúde", false,
                782.00, 13.50, 16.40, 6.00, 0.65, 1.50, 2800,
                "Lideranca global em tratamentos GLP-1 para obesidade e diabetes.",
                "Valuation extremo (P/L > 55x)."));
        list.add(stock("UNH", "UnitedHealth Group Inc.", "Saúde", false,
                512.00, 27.60, 108.00, 8.40, 0.24, 1.25, 2100,
                "Escala vertical em planos de saude e servicos Optum.",
                "Risco regulatorio e sinistralidade medica."));
        list.add(stock("JNJ", "Johnson & Johnson", "Saúde", false,
                152.00, 9.90, 29.80, 4.96, 0.31, 0.45, 1100,
                "Dividend King com mais de 60 anos aumentando dividendos em USD.",
                "Exposicao a litigios legais pontuais.", "DIVIDENDOS_USD", "DIVIDEND_KING"));
        list.add(stock("ABBV", "AbbVie Inc.", "Saúde", false,
                178.00, 11.40, 3.60, 6.56, 0.65, 2.40, 1050,
                "Crescimento forte de Skyrizi/Rinvoq e dividendos crescentes.",
                "Alavancagem moderada pos-aquisicoes.", "DIVIDENDOS_USD", "DIVIDEND_KING"));
        list.add(stock("MRK", "Merck & Co. Inc.", "Saúde", false,
                102.00, 7.60, 17.80, 3.24, 0.41, 0.85, 1100,
                "P/L razoavel em USD e dividendos acima de 3%.",
                "Concentracao de receita em Keytruda.", "DIVIDENDOS_USD"));
        list.add(stock("TMO", "Thermo Fisher Scientific Inc.", "Saúde", false,
                525.00, 21.80, 128.00, 1.56, 0.16, 2.45, 860,
                "Fornecedor essencial de equipamentos e reagentes para biotecnologia.",
                "Ciclo de gastos em P&D de farmaceuticas."));
        list.add(stock("ABT", "Abbott Laboratories", "Saúde", false,
                114.00, 4.70, 23.00, 2.36, 0.20, 0.85, 680,
                "Dividend King em dispositivos medicos (FreeStyle Libre) e diagnosticos.",
                "Normalizacao pos-pandemia em testes rapidos.", "DIVIDEND_KING"));
        list.add(stock("DHR", "Danaher Corporation", "Saúde", false,
                232.00, 7.60, 72.00, 1.08, 0.11, 1.90, 620,
                "Portifolio focado em ciencias da vida e diagnostico de alta recorrencia.",
                "Multiplo P/L proximo de 30x."));
        list.add(stock("AMGN", "Amgen Inc.", "Saúde", false,
                268.00, 19.60, 11.80, 9.52, 0.68, 2.95, 760,
                "Portifolio de biotecnologia maduro com yield acima de 3,5% em USD.",
                "Alavancagem elevada apos aquisicao da Horizon.", "DIVIDENDOS_USD"));
        list.add(stock("PFE", "Pfizer Inc.", "Saúde", false,
                26.50, 2.85, 15.80, 1.72, 0.14, 2.75, 980,
                "Yield alto acima de 6% em dolar e P/L baixo em processo de retomada.",
                "Queda de receitas pos-COVID e patentes expirando.", "DIVIDENDOS_USD"));
        list.add(stock("ISRG", "Intuitive Surgical Inc.", "Saúde", false,
                525.00, 7.10, 44.00, 0.0, 0.17, -2.50, 920,
                "Lider absoluta em cirurgia robotica (da Vinci) com receita recorrente.",
                "Valuation muito esticado (>70x lucro)."));
        list.add(stock("SYK", "Stryker Corporation", "Saúde", false,
                368.00, 12.15, 53.00, 3.36, 0.22, 1.95, 540,
                "Implantes ortopedicos e robotica cirurgica Mako com forte demanda.",
                "Multiplo P/L em torno de 30x."));
        list.add(stock("BSX", "Boston Scientific Corporation", "Saúde", false,
                90.00, 2.48, 14.20, 0.0, 0.18, 1.90, 680,
                "Crescimento acelerado em cardiologia intervencionista.",
                "Multiplo P/L acima de 35x."));
        list.add(stock("MDT", "Medtronic plc", "Saúde", false,
                81.00, 5.45, 39.50, 2.80, 0.14, 2.05, 510,
                "Dividend Aristocrat em dispositivos medicos com yield ~3,5% e P/L ~15x.",
                "Crescimento organico moderado nos ultimos anos.", "DIVIDENDOS_USD", "DIVIDEND_ARISTOCRAT"));
        list.add(stock("BMY", "Bristol-Myers Squibb Co.", "Saúde", false,
                56.00, 6.20, 9.20, 2.48, 0.42, 2.45, 650,
                "P/L abaixo de 10x e dividendos acima de 4,4% em dolar.",
                "Expiracao de patentes relevantes exige renovacao do pipeline.", "DIVIDENDOS_USD"));
        list.add(stock("GILD", "Gilead Sciences Inc.", "Saúde", false,
                92.00, 7.10, 15.60, 3.08, 0.40, 1.55, 640,
                "Franquia lider em HIV e oncologia com DY > 3,3% e P/L razoavel.",
                "Concentracao de lucros na linha de antivirais.", "DIVIDENDOS_USD"));
        list.add(stock("VRTX", "Vertex Pharmaceuticals Inc.", "Saúde", false,
                408.00, 16.50, 68.00, 0.0, 0.25, -2.30, 690,
                "Monopolio em fibrose cistica e expansao em terapias para dor sem opioides.",
                "Risco clinico em novos lancamentos fora da franquia principal."));
        list.add(stock("REGN", "Regeneron Pharmaceuticals Inc.", "Saúde", false,
                720.00, 44.50, 260.00, 0.0, 0.18, -2.10, 580,
                "Caixa liquido robusto, Dupixent em forte expansao e P/L ~16x.",
                "Concorrencia biossimilar para Eylea."));
        list.add(stock("CI", "The Cigna Group", "Saúde", false,
                282.00, 28.40, 146.00, 5.60, 0.19, 1.85, 590,
                "P/L baixo (~10x) com forte geracao de caixa em servicos de farmacia.",
                "Risco regulatorio sobre PBMs nos EUA."));
        list.add(stock("ELV", "Elevance Health Inc.", "Saúde", false,
                372.00, 33.10, 178.00, 6.52, 0.18, 1.45, 540,
                "P/L descontado (~11x) em operacao integrada de planos de saude.",
                "Pressao de custos medicos no segmento Medicaid."));
        list.add(stock("CVS", "CVS Health Corporation", "Saúde", false,
                46.00, 5.40, 60.00, 2.66, 0.11, 2.95, 560,
                "Yield alto em USD e negociacao abaixo do valor patrimonial.",
                "Margens pressionadas na Aetna e varejo farmaceutico.", "DIVIDENDOS_USD"));
        list.add(stock("MCK", "McKesson Corporation", "Saúde", false,
                575.00, 32.60, 12.00, 2.84, 0.85, 0.65, 490,
                "Oligopolio na distribuicao farmaceutica americana com alta geracao de caixa.",
                "Margens operacionais estreitas tipicas de distribuicao."));
        list.add(stock("COR", "Cencora Inc.", "Saúde", false,
                228.00, 14.50, 8.50, 2.20, 0.72, 0.80, 320,
                "Distribuicao de medicamentos especiais com demanda inelastica.",
                "Sensivel a negociacoes de precos de farmaceuticas."));
        list.add(stock("CAH", "Cardinal Health Inc.", "Saúde", false,
                119.00, 7.80, 5.20, 2.02, 0.55, 0.70, 260,
                "Dividend Aristocrat em distribuicao medica com P/L ~15x.",
                "Baixa margem bruta no segmento de suprimentos.", "DIVIDEND_ARISTOCRAT"));
        list.add(stock("HCA", "HCA Healthcare Inc.", "Saúde", false,
                305.00, 22.40, -10.00, 2.64, 0.45, 2.85, 440,
                "Maior rede hospitalar privada dos EUA com P/L ~13,6x.",
                "Alavancagem relevante e custos de mao de obra hospitalar."));
        list.add(stock("ZTS", "Zoetis Inc.", "Saúde", false,
                166.00, 5.95, 11.40, 2.00, 0.48, 1.35, 390,
                "Lider global absoluta em saude animal com margens elevadas.",
                "Multiplo P/L proximo de 28x."));
        list.add(stock("BDX", "Becton Dickinson and Company", "Saúde", false,
                228.00, 13.80, 89.00, 4.16, 0.15, 2.75, 340,
                "Dividend King em insumos hospitalares essenciais de uso diario.",
                "Crescimento organico moderado.", "DIVIDEND_KING"));
        list.add(stock("EW", "Edwards Lifesciences Corp.", "Saúde", false,
                74.00, 2.55, 15.80, 0.0, 0.17, -1.10, 380,
                "Lideranca em valvulas cardiacas transcateter (TAVR) com caixa liquido.",
                "Desaceleracao pontual na adocao de novos centros."));
        list.add(stock("IDXX", "IDEXX Laboratories Inc.", "Saúde", false,
                420.00, 10.90, 20.50, 0.0, 0.56, 0.55, 240,
                "Diagnostico veterinario de alta recorrencia e ROE acima de 50%.",
                "Valuation exigente (~38x lucro)."));
        list.add(stock("HUM", "Humana Inc.", "Saúde", false,
                258.00, 16.50, 136.00, 3.54, 0.12, 1.25, 420,
                "Grande operadora de Medicare Advantage negociando com desconto historico.",
                "Pressao regulatoria nas notas de reembolso Medicare."));

        // =====================================================================
        // 5. STOCK_US — Consumo Basico (24)
        // =====================================================================
        list.add(stock("KO", "The Coca-Cola Company", "Consumo Básico", false,
                63.00, 2.85, 6.20, 1.94, 0.41, 2.00, 950,
                "Marca global defensiva e Dividend King em dolar.",
                "Crescimento organico moderado e P/L ~22x.", "DIVIDENDOS_USD", "DIVIDEND_KING"));
        list.add(stock("PG", "Procter & Gamble Co.", "Consumo Básico", false,
                168.00, 6.80, 21.50, 4.03, 0.31, 1.10, 1150,
                "Consumo basico resiliente com poder de preco global.",
                "Multiplo esticado frente ao crescimento historico.", "DIVIDEND_KING"));
        list.add(stock("PEP", "PepsiCo Inc.", "Consumo Básico", false,
                154.00, 8.15, 14.20, 5.42, 0.52, 2.15, 880,
                "Dividend King com yield em USD proximo ao Treasury 10Y.",
                "Pressao de volumes em snacks nos EUA.", "DIVIDENDOS_USD", "DIVIDEND_KING"));
        list.add(stock("COST", "Costco Wholesale Corp.", "Consumo Básico", false,
                928.00, 17.10, 54.00, 4.64, 0.30, -0.35, 1900,
                "Fidelizacao acima de 90% e caixa liquido.",
                "Valuation historicamente muito esticado."));
        list.add(stock("WMT", "Walmart Inc.", "Consumo Básico", false,
                92.00, 2.45, 11.10, 0.83, 0.22, 1.15, 1450,
                "Escala global imbativel e avanco em e-commerce e publicidade.",
                "P/L elevado para varejo fisico.", "DIVIDEND_KING"));
        list.add(stock("PM", "Philip Morris International", "Consumo Básico", false,
                122.00, 6.50, -6.50, 5.40, 0.65, 2.85, 620,
                "Transicao bem-sucedida para produtos sem fumaca (IQOS/ZYN) e DY > 4,4%.",
                "Risco regulatorio setorial.", "DIVIDENDOS_USD"));
        list.add(stock("MO", "Altria Group Inc.", "Consumo Básico", false,
                53.00, 5.15, -2.00, 4.08, 0.72, 1.95, 440,
                "Dividend King com yield acima de 7,5% em USD e P/L ~10x.",
                "Declinio estrutural de volumes de cigarros nos EUA.", "DIVIDENDOS_USD", "DIVIDEND_KING"));
        list.add(stock("MDLZ", "Mondelez International Inc.", "Consumo Básico", false,
                61.00, 3.45, 21.00, 1.88, 0.17, 2.45, 480,
                "Marcas globais lideres em biscoitos e chocolates com DY > 3%.",
                "Inflacao do cacau pressionando margens no curto prazo.", "DIVIDENDOS_USD"));
        list.add(stock("CL", "Colgate-Palmolive Company", "Consumo Básico", false,
                91.00, 3.60, 1.40, 2.00, 0.85, 1.65, 390,
                "Dividend King com lideranca global em higiene bucal e nutricao pet.",
                "Exposicao cambial a mercados emergentes.", "DIVIDEND_KING"));
        list.add(stock("KMB", "Kimberly-Clark Corporation", "Consumo Básico", false,
                132.00, 7.30, 3.50, 4.88, 0.75, 1.95, 280,
                "Dividend King defensivo com yield ~3,7% em dolar.",
                "Competicao de marcas proprias de supermercados.", "DIVIDENDOS_USD", "DIVIDEND_KING"));
        list.add(stock("GIS", "General Mills Inc.", "Consumo Básico", false,
                64.00, 4.45, 17.20, 2.40, 0.25, 2.80, 290,
                "Alimentos embalados defensivos, P/L ~14x e yield ~3,75%.",
                "Crescimento de volume lento em alimentos tradicionais.", "DIVIDENDOS_USD"));
        list.add(stock("KHC", "The Kraft Heinz Company", "Consumo Básico", false,
                31.00, 3.00, 41.20, 1.60, 0.08, 2.95, 310,
                "Yield acima de 5% em USD e P/L ~10x.",
                "Baixo crescimento organico e marcas maduras.", "DIVIDENDOS_USD"));
        list.add(stock("HSY", "The Hershey Company", "Consumo Básico", false,
                172.00, 9.20, 21.50, 5.48, 0.42, 1.65, 290,
                "Forte poder de marca em confeitaria nos EUA e DY > 3,1%.",
                "Alta historica nos precos do cacau.", "DIVIDENDOS_USD"));
        list.add(stock("SYY", "Sysco Corporation", "Consumo Básico", false,
                76.00, 4.50, 4.20, 2.04, 0.65, 2.75, 250,
                "Dividend King lider na distribuicao de alimentos para restaurantes.",
                "Margens operacionais estreitas.", "DIVIDENDOS_USD", "DIVIDEND_KING"));
        list.add(stock("KR", "The Kroger Co.", "Consumo Básico", false,
                61.00, 4.45, 16.80, 1.28, 0.26, 1.45, 340,
                "Maior rede pura de supermercados dos EUA com P/L ~13,7x.",
                "Concorrencia de precos contra Walmart e Costco."));
        list.add(stock("TGT", "Target Corporation", "Consumo Básico", false,
                135.00, 8.95, 31.00, 4.48, 0.29, 1.60, 620,
                "Dividend King com yield ~3,3% e P/L ~15x em recuperacao.",
                "Vendas discricionarias sensiveis ao consumidor americano.", "DIVIDENDOS_USD", "DIVIDEND_KING"));
        list.add(stock("STZ", "Constellation Brands Inc.", "Consumo Básico", false,
                224.00, 13.70, 53.00, 4.04, 0.25, 2.85, 330,
                "Portifolio lider em cervejas importadas premium (Modelo/Corona).",
                "Desaceleracao no segmento de vinhos e destilados."));
        list.add(stock("MNST", "Monster Beverage Corporation", "Consumo Básico", false,
                53.00, 1.72, 7.60, 0.0, 0.23, -1.60, 310,
                "Alta rentabilidade e expansao internacional em energeticos.",
                "Multiplo acima de 30x e novos competidores no segmento."));
        list.add(stock("KDP", "Keurig Dr Pepper Inc.", "Consumo Básico", false,
                32.50, 1.92, 18.80, 0.92, 0.11, 2.90, 310,
                "Portifolio defensivo de bebidas frias e cafe com DY ~2,8%.",
                "Pressao competitiva no negocio de capsulas de cafe.", "DIVIDENDOS_USD"));
        list.add(stock("ADM", "Archer-Daniels-Midland Co.", "Consumo Básico", false,
                51.00, 4.85, 46.50, 2.00, 0.12, 1.65, 260,
                "Dividend King do agronegocio global com P/L ~10,5x e DY ~3,9%.",
                "Ciclicidade de margens de esmagamento de graos.", "DIVIDENDOS_USD", "DIVIDEND_KING"));
        list.add(stock("CHD", "Church & Dwight Co. Inc.", "Consumo Básico", false,
                105.00, 3.45, 17.50, 1.14, 0.21, 1.45, 180,
                "Marcas acessiveis de limpeza e higiene com fluxo de caixa estavel.",
                "Multiplo P/L proximo de 30x."));
        list.add(stock("CLX", "The Clorox Company", "Consumo Básico", false,
                162.00, 6.80, 2.10, 4.88, 0.65, 2.25, 190,
                "Dividend Aristocrat defensivo com yield ~3% em dolar.",
                "Volume pressionado por marcas proprias.", "DIVIDENDOS_USD", "DIVIDEND_ARISTOCRAT"));
        list.add(stock("MKC", "McCormick & Company Inc.", "Consumo Básico", false,
                76.00, 2.95, 20.20, 1.80, 0.15, 2.90, 170,
                "Lider global em temperos e sabores com historico consistente de dividendos.",
                "Endividamento moderado e P/L ~25x.", "DIVIDEND_ARISTOCRAT"));
        list.add(stock("EL", "The Estee Lauder Companies", "Consumo Básico", false,
                75.00, 2.10, 15.20, 1.40, 0.12, 2.60, 270,
                "Portifolio global de cosmeticos de prestigio em reestruturacao.",
                "Demanda fraca no mercado chines e travel retail."));

        // =====================================================================
        // 6. STOCK_US — Consumo Discricionario (24)
        // =====================================================================
        list.add(stock("AMZN", "Amazon.com Inc.", "Consumo Discricionário", false,
                220.00, 5.10, 24.80, 0.0, 0.22, 0.15, 8400,
                "Crescimento acelerado em AWS e publicidade digital.",
                "Nao paga dividendos; foco em reinvestimento.", "BIG_TECH"));
        list.add(stock("TSLA", "Tesla Inc.", "Consumo Discricionário", false,
                420.00, 2.85, 22.00, 0.0, 0.14, -1.20, 22000,
                "Lideranca em veiculos eletricos, energia estacionaria e IA autonoma.",
                "Valuation extremo (>100x lucro) e alta volatilidade.", "BIG_TECH"));
        list.add(stock("HD", "The Home Depot Inc.", "Consumo Discricionário", false,
                398.00, 15.10, 5.90, 9.00, 0.95, 1.85, 1250,
                "Lideranca no mercado de reforma e construcao nos EUA.",
                "Sensibilidade a juros de hipoteca."));
        list.add(stock("MCD", "McDonald's Corporation", "Consumo Discricionário", false,
                292.00, 11.70, -6.20, 7.08, 0.48, 2.75, 920,
                "Modelo de franquias com fluxo de caixa altamente previsivel.",
                "Patrimonio liquido contabil negativo por recompras.", "DIVIDEND_ARISTOCRAT"));
        list.add(stock("LOW", "Lowe's Companies Inc.", "Consumo Discricionário", false,
                252.00, 11.90, -16.00, 4.60, 0.65, 2.65, 620,
                "Dividend King em reforma residencial com forte recompra de acoes.",
                "Demanda sensivel ao ciclo imobiliario dos EUA.", "DIVIDEND_KING"));
        list.add(stock("TJX", "The TJX Companies Inc.", "Consumo Discricionário", false,
                122.00, 4.20, 7.20, 1.50, 0.56, -0.40, 590,
                "Lider mundial em varejo off-price com caixa liquido e alta resiliencia.",
                "Multiplo P/L proximo de 29x."));
        list.add(stock("BKNG", "Booking Holdings Inc.", "Consumo Discricionário", false,
                5020.00, 182.00, -120.00, 35.00, 0.85, 0.15, 1100,
                "Plataforma global dominante de reservas de viagens com margens altissimas.",
                "Sensivel a desaceleracao do turismo global."));
        list.add(stock("NKE", "NIKE Inc.", "Consumo Discricionário", false,
                76.00, 2.75, 9.60, 1.60, 0.28, -0.15, 850,
                "Marca esportiva global iconica com balanco solido em plano de virada.",
                "Perda recente de share em corrida e lifestyle."));
        list.add(stock("SBUX", "Starbucks Corporation", "Consumo Discricionário", false,
                92.00, 3.30, -6.50, 2.44, 0.42, 2.55, 760,
                "Marca global de cafeterias em reposicionamento com DY ~2,65%.",
                "Pressao de vendas mesmas lojas na China e EUA.", "DIVIDENDOS_USD"));
        list.add(stock("CMG", "Chipotle Mexican Grill Inc.", "Consumo Discricionário", false,
                61.00, 1.12, 2.70, 0.0, 0.41, -0.80, 740,
                "Forte expansao de lojas proprias com caixa liquido e alta margem.",
                "Valuation muito esticado (>50x lucro)."));
        list.add(stock("MAR", "Marriott International Inc.", "Consumo Discricionário", false,
                282.00, 9.50, -8.00, 2.52, 0.65, 2.75, 420,
                "Maior rede hoteleira do mundo em modelo asset-light de franquias.",
                "Ciclicidade de viagens corporativas e lazer."));
        list.add(stock("HLT", "Hilton Worldwide Holdings Inc.", "Consumo Discricionário", false,
                250.00, 7.15, -14.00, 0.60, 0.58, 2.85, 380,
                "Crescimento liquido consistente de quartos em modelo de royalties.",
                "Multiplo P/L acima de 34x."));
        list.add(stock("ORLY", "O'Reilly Automotive Inc.", "Consumo Discricionário", false,
                1210.00, 41.20, -25.00, 0.0, 0.72, 1.55, 410,
                "Resiliencia secular em autopecas e recompras disciplinares.",
                "Multiplo P/L ~29x sem distribuicao de dividendos."));
        list.add(stock("AZO", "AutoZone Inc.", "Consumo Discricionário", false,
                3250.00, 152.00, -260.00, 0.0, 0.85, 2.15, 390,
                "Alta geracao de caixa em reposicao automotiva e recompras constantes.",
                "Nao paga dividendos."));
        list.add(stock("ROST", "Ross Stores Inc.", "Consumo Discricionário", false,
                152.00, 6.25, 15.80, 1.47, 0.40, -0.70, 340,
                "Varejo off-price com caixa liquido e ROE consistente de ~40%.",
                "Foco concentrado no mercado domestico americano."));
        list.add(stock("DHI", "D.R. Horton Inc.", "Consumo Discricionário", false,
                142.00, 14.20, 76.00, 1.60, 0.19, 0.25, 510,
                "Maior construtora residencial dos EUA com P/L ~10x e baixa divida.",
                "Sensivel as taxas de hipotecas de 30 anos."));
        list.add(stock("LEN", "Lennar Corporation", "Consumo Discricionário", false,
                140.00, 14.10, 99.00, 2.00, 0.14, -0.35, 420,
                "Operacao eficiente em construcao residencial com caixa liquido.",
                "Pressao de incentivos comerciais quando juros sobem."));
        list.add(stock("PHM", "PulteGroup Inc.", "Consumo Discricionário", false,
                111.00, 13.50, 56.00, 0.88, 0.25, 0.05, 290,
                "P/L abaixo de 9x e ROE acima de 24% no setor imobiliario dos EUA.",
                "Ciclicidade do mercado habitacional."));
        list.add(stock("GM", "General Motors Company", "Consumo Discricionário", false,
                53.00, 10.20, 64.00, 0.48, 0.16, 1.40, 580,
                "P/L baixo (~5x) com fortes recompras e lucros em picapes/SUVs.",
                "Transicao intensiva em capital para eletricos e sindicatos."));
        list.add(stock("F", "Ford Motor Company", "Consumo Discricionário", false,
                10.10, 1.65, 11.20, 0.60, 0.14, 1.85, 520,
                "Yield alto acima de 5,8% em USD e divisao comercial Ford Pro rentavel.",
                "Prejuizos operacionais na divisao de veiculos eletricos.", "DIVIDENDOS_USD"));
        list.add(stock("LULU", "Lululemon Athletica Inc.", "Consumo Discricionário", false,
                382.00, 14.20, 34.50, 0.0, 0.40, -0.95, 620,
                "Margens brutas elevadas e expansao internacional acelerada.",
                "Competicao crescente em vestuario athleisure nos EUA."));
        list.add(stock("YUM", "Yum! Brands Inc.", "Consumo Discricionário", false,
                135.00, 5.65, -28.00, 2.68, 0.48, 3.20, 240,
                "Dona de KFC, Taco Bell e Pizza Hut com 98% de franquias.",
                "Alavancagem acima de 3x EBITDA."));
        list.add(stock("DRI", "Darden Restaurants Inc.", "Consumo Discricionário", false,
                186.00, 9.45, 18.20, 5.60, 0.48, 1.95, 210,
                "Lider em casual dining (Olive Garden) com DY ~3% e P/L ~19x.",
                "Inflacao de alimentos e mao de obra em restaurantes.", "DIVIDENDOS_USD"));
        list.add(stock("ABNB", "Airbnb Inc.", "Consumo Discricionário", false,
                134.00, 4.35, 12.80, 0.0, 0.35, -2.60, 680,
                "Forte geracao de caixa livre e caixa liquido em hospedagem global.",
                "Regulacao municipal em grandes centros turisticos."));

        // =====================================================================
        // 7. STOCK_US — Industria & Defesa (26)
        // =====================================================================
        list.add(stock("GE", "GE Aerospace", "Indústria & Defesa", false,
                172.00, 4.40, 18.50, 1.12, 0.24, 0.90, 980,
                "Lider mundial em motores aeronauticos com receita recorrente de manutencao.",
                "Multiplo P/L elevado acima de 38x."));
        list.add(stock("CAT", "Caterpillar Inc.", "Indústria & Defesa", false,
                368.00, 21.60, 39.50, 5.64, 0.54, 1.35, 920,
                "Dividend Aristocrat beneficiado por infraestrutura, mineracao e energia.",
                "Ciclicidade global de commodities e construcao.", "DIVIDEND_ARISTOCRAT"));
        list.add(stock("RTX", "RTX Corporation", "Indústria & Defesa", false,
                118.00, 5.55, 45.20, 2.52, 0.13, 2.75, 620,
                "Carteira recorde em defesa e aviacao comercial (Pratt & Whitney / Raytheon).",
                "Custos de inspecao de motores e divida moderada."));
        list.add(stock("HON", "Honeywell International Inc.", "Indústria & Defesa", false,
                226.00, 10.10, 27.50, 4.52, 0.34, 1.75, 740,
                "Automacao industrial, aeroespacial e transicao energetica com alta margem.",
                "Crescimento organico moderado em segmentos ciclicos."));
        list.add(stock("UNP", "Union Pacific Corporation", "Indústria & Defesa", false,
                232.00, 11.15, 27.80, 5.36, 0.40, 2.65, 640,
                "Malha ferroviaria estrategica no oeste dos EUA com alto poder de preco.",
                "Volumes sensiveis a atividade industrial."));
        list.add(stock("ETN", "Eaton Corporation plc", "Indústria & Defesa", false,
                338.00, 10.80, 47.00, 3.76, 0.22, 1.45, 790,
                "Beneficiaria direta da eletrificacao e infraestrutura eletrica para data centers IA.",
                "Multiplo P/L proximo de 31x."));
        list.add(stock("DE", "Deere & Company", "Indústria & Defesa", false,
                428.00, 23.50, 82.00, 6.48, 0.30, 2.15, 620,
                "Lider global em maquinario agricola de precisao com forte ROE.",
                "Ciclo de renda agricola e precos de graos."));
        list.add(stock("LMT", "Lockheed Martin Corporation", "Indústria & Defesa", false,
                492.00, 27.80, 28.00, 13.20, 0.85, 1.65, 710,
                "Principal contratada de defesa dos EUA com contratos plurianuais e DY ~2,7%.",
                "Dependencia do orcamento federal de defesa americano.", "DIVIDENDOS_USD"));
        list.add(stock("UPS", "United Parcel Service Inc.", "Indústria & Defesa", false,
                128.00, 7.65, 20.50, 6.52, 0.36, 1.75, 580,
                "Logistica global integrada com yield acima de 5% em dolar.",
                "Pressao salarial e competicao de entregas proprias da Amazon.", "DIVIDENDOS_USD"));
        list.add(stock("GD", "General Dynamics Corporation", "Indústria & Defesa", false,
                266.00, 14.30, 82.00, 5.68, 0.17, 1.45, 390,
                "Dividend Aristocrat em defesa naval/terrestre e jatos Gulfstream.",
                "Atrasos pontuais em entregas aeroespaciais.", "DIVIDEND_ARISTOCRAT"));
        list.add(stock("NOC", "Northrop Grumman Corporation", "Indústria & Defesa", false,
                474.00, 25.80, 102.00, 8.24, 0.25, 2.25, 360,
                "Programas estrategicos espaciais e de defesa com receita previsivel.",
                "Margens em contratos de preco fixo."));
        list.add(stock("ITW", "Illinois Tool Works Inc.", "Indústria & Defesa", false,
                258.00, 10.25, 11.20, 6.00, 0.85, 1.65, 280,
                "Dividend King industrial com margens operacionais acima de 25%.",
                "Crescimento organico moderado.", "DIVIDEND_KING"));
        list.add(stock("EMR", "Emerson Electric Co.", "Indústria & Defesa", false,
                125.00, 5.50, 37.50, 2.11, 0.15, 1.85, 340,
                "Dividend King focado em automacao industrial e software de processos.",
                "Sensibilidade a capex industrial global.", "DIVIDEND_KING"));
        list.add(stock("PH", "Parker-Hannifin Corporation", "Indústria & Defesa", false,
                645.00, 26.20, 96.00, 6.52, 0.27, 2.05, 420,
                "Dividend King em controle de movimento e sistemas aeroespaciais.",
                "Ciclicidade em manufatura pesada.", "DIVIDEND_KING"));
        list.add(stock("WM", "Waste Management Inc.", "Indústria & Defesa", false,
                205.00, 7.35, 19.50, 3.30, 0.36, 2.65, 410,
                "Ativos insubstituiveis de aterros e reciclagem com receita resiliente.",
                "Multiplo P/L proximo de 28x."));
        list.add(stock("RSG", "Republic Services Inc.", "Indústria & Defesa", false,
                204.00, 6.30, 35.50, 2.32, 0.18, 2.55, 280,
                "Receita recorrente em gestao ambiental e coleta de residuos.",
                "Multiplo elevado (~32x lucro)."));
        list.add(stock("CSX", "CSX Corporation", "Indústria & Defesa", false,
                33.00, 1.92, 6.40, 0.48, 0.29, 2.50, 420,
                "Ferrovia estrategica na costa leste dos EUA com P/L ~17x.",
                "Exposicao ao transporte de carvao e cargas ciclicas."));
        list.add(stock("NSC", "Norfolk Southern Corporation", "Indústria & Defesa", false,
                238.00, 12.10, 61.00, 5.40, 0.20, 2.85, 310,
                "Malha ferroviaria complementar com ganhos de eficiencia operacional.",
                "Custos regulatorios e operacionais."));
        list.add(stock("FDX", "FedEx Corporation", "Indústria & Defesa", false,
                282.00, 19.60, 112.00, 5.52, 0.17, 1.85, 510,
                "P/L ~14x e plano DRIVE de reducao estrutural de custos.",
                "Volumes de frete sensiveis ao comercio global."));
        list.add(stock("CTAS", "Cintas Corporation", "Indústria & Defesa", false,
                188.00, 4.25, 10.80, 1.56, 0.39, 1.05, 380,
                "Dividend Aristocrat em aluguel de uniformes e seguranca corporativa.",
                "Valuation muito esticado (>44x lucro).", "DIVIDEND_ARISTOCRAT"));
        list.add(stock("PCAR", "PACCAR Inc.", "Indústria & Defesa", false,
                106.00, 8.20, 35.00, 4.30, 0.24, -0.30, 340,
                "Fabricante premium de caminhoes (Kenworth/Peterbilt) com dividendos extras.",
                "Ciclo de encomendas de frete rodoviario.", "DIVIDENDOS_USD"));
        list.add(stock("GWW", "W.W. Grainger Inc.", "Indústria & Defesa", false,
                1080.00, 39.20, 74.00, 8.20, 0.54, 0.55, 290,
                "Dividend King na distribuicao de suprimentos industriais MRO.",
                "Multiplo P/L proximo de 27,5x.", "DIVIDEND_KING"));
        list.add(stock("MMM", "3M Company", "Indústria & Defesa", false,
                131.00, 7.35, 9.20, 2.80, 0.45, 1.85, 440,
                "Reestruturacao pos-spin-off da Solventum e acordo de litigios encaminhado.",
                "Dividendo reajustado apos reestruturacao."));
        list.add(stock("FAST", "Fastenal Company", "Indústria & Defesa", false,
                73.00, 2.05, 6.40, 1.56, 0.32, 0.15, 260,
                "Distribuicao industrial com maquinas on-site e balanco quase sem divida.",
                "Multiplo P/L elevado (~35x)."));
        list.add(stock("URI", "United Rentals Inc.", "Indústria & Defesa", false,
                735.00, 43.50, 128.00, 6.52, 0.34, 1.95, 460,
                "Maior locadora de equipamentos industriais da America do Norte (P/L ~17x).",
                "Sensivel ao ciclo de construcao nao residencial."));
        list.add(stock("BA", "The Boeing Company", "Indústria & Defesa", false,
                176.00, 2.10, -25.00, 0.0, 0.06, 3.40, 1350,
                "Duopolio global na fabricacao de aeronaves comerciais com carteira longa.",
                "Execucao industrial, qualidade e alto endividamento."));

        // =====================================================================
        // 8. STOCK_US — Energia (14)
        // =====================================================================
        list.add(stock("CVX", "Chevron Corporation", "Energia", false,
                148.00, 11.20, 87.50, 6.52, 0.13, 0.45, 1200,
                "Balanco conservador e yield em USD acima do Treasury 10Y.",
                "Empresa ciclica exposta ao preco do petroleo.", "DIVIDENDOS_USD", "DIVIDEND_ARISTOCRAT"));
        list.add(stock("XOM", "Exxon Mobil Corporation", "Energia", false,
                112.00, 8.10, 61.20, 3.96, 0.14, 0.35, 1650,
                "Ativos de baixo custo no Permiano e Guiana com dividendos crescentes.",
                "Exposicao ao ciclo das commodities energeticas.", "DIVIDENDOS_USD", "DIVIDEND_ARISTOCRAT"));
        list.add(stock("COP", "ConocoPhillips", "Energia", false,
                100.00, 8.15, 43.00, 3.12, 0.19, 0.55, 720,
                "Produtora independente de baixo breakeven e forte disciplina de capital.",
                "Volatilidade do petroleo Brent/WTI.", "DIVIDENDOS_USD"));
        list.add(stock("EOG", "EOG Resources Inc.", "Energia", false,
                124.00, 11.50, 51.00, 3.90, 0.22, -0.15, 490,
                "Caixa liquido, P/L ~10,8x e politica transparente de retorno de caixa.",
                "Exposicao direta a precos de oleo e gas nos EUA.", "DIVIDENDOS_USD"));
        list.add(stock("SLB", "Schlumberger N.V.", "Energia", false,
                39.00, 3.40, 14.80, 1.10, 0.23, 1.15, 480,
                "Lider global em tecnologia e servicos offshore de petroleo (P/L ~11,5x).",
                "Sensivel ao capex internacional das petroliferas.", "DIVIDENDOS_USD"));
        list.add(stock("MPC", "Marathon Petroleum Corp.", "Energia", false,
                142.00, 14.50, 59.00, 3.64, 0.25, 1.35, 460,
                "Maior refinadora dos EUA com forte programa de recompras de acoes.",
                "Margens de refino (crack spreads) ciclicas.", "DIVIDENDOS_USD"));
        list.add(stock("PSX", "Phillips 66", "Energia", false,
                118.00, 10.20, 68.00, 4.60, 0.15, 2.05, 360,
                "Refino, midstream e quimicos com yield ~3,9% em dolar.",
                "Ciclicidade de margens de refino.", "DIVIDENDOS_USD"));
        list.add(stock("VLO", "Valero Energy Corporation", "Energia", false,
                124.00, 11.80, 78.00, 4.28, 0.15, 0.95, 390,
                "Refinarias complexas de baixo custo e DY ~3,45%.",
                "Sensibilidade a spreads de derivados.", "DIVIDENDOS_USD"));
        list.add(stock("OXY", "Occidental Petroleum Corp.", "Energia", false,
                50.00, 3.65, 29.00, 0.88, 0.13, 1.75, 490,
                "Posicao relevante da Berkshire Hathaway e projetos de captura de carbono.",
                "Endividamento ainda em reducao pos-aquisicoes."));
        list.add(stock("WMB", "The Williams Companies Inc.", "Energia", false,
                54.00, 2.10, 10.50, 1.90, 0.19, 3.30, 380,
                "Gasodutos estrategicos nos EUA com receita contratada e DY ~3,5%.",
                "Alavancagem tipica de infraestrutura midstream.", "DIVIDENDOS_USD"));
        list.add(stock("KMI", "Kinder Morgan Inc.", "Energia", false,
                27.00, 1.25, 13.80, 1.15, 0.10, 3.35, 390,
                "Grande malha de dutos de gas natural com yield ~4,25% em USD.",
                "Crescimento moderado e divida relevante.", "DIVIDENDOS_USD"));
        list.add(stock("OKE", "ONEOK Inc.", "Energia", false,
                102.00, 5.40, 29.00, 3.96, 0.18, 3.25, 360,
                "Infraestrutura de NGLs e gas natural com contratos fee-based e DY ~3,9%.",
                "Integracao de aquisicoes recentes.", "DIVIDENDOS_USD"));
        list.add(stock("BKR", "Baker Hughes Company", "Energia", false,
                41.00, 2.35, 16.50, 0.84, 0.14, 0.90, 310,
                "Equipamentos de GNL e tecnologia energetica com carteira robusta.",
                "Ciclo de investimentos em energia."));
        list.add(stock("HAL", "Halliburton Company", "Energia", false,
                28.00, 3.05, 11.80, 0.68, 0.26, 1.25, 310,
                "Lider em servicos de completacao na America do Norte com P/L ~9x.",
                "Forte exposicao a atividade de shale nos EUA."));

        // =====================================================================
        // 9. STOCK_US — Comunicacao & Midia (9)
        // =====================================================================
        list.add(stock("NFLX", "Netflix Inc.", "Comunicação & Mídia", false,
                910.00, 20.50, 55.00, 0.0, 0.36, 0.65, 2900,
                "Lider global de streaming com alavancagem operacional e plano com anuncios.",
                "Multiplo P/L elevado acima de 44x.", "BIG_TECH"));
        list.add(stock("DIS", "The Walt Disney Company", "Comunicação & Mídia", false,
                112.00, 5.10, 55.50, 1.00, 0.10, 2.10, 980,
                "Parques tematicos de alta margem e streaming atingindo lucratividade.",
                "Declinio estrutural da TV linear a cabo."));
        list.add(stock("CMCSA", "Comcast Corporation", "Comunicação & Mídia", false,
                38.50, 4.25, 22.00, 1.24, 0.19, 2.35, 680,
                "P/L baixo (~9x), forte fluxo de caixa livre e DY ~3,2% em dolar.",
                "Competicao de banda larga fixa sem fio (FWA).", "DIVIDENDOS_USD"));
        list.add(stock("VZ", "Verizon Communications Inc.", "Comunicação & Mídia", false,
                40.50, 4.55, 23.00, 2.71, 0.19, 2.95, 760,
                "Yield elevado acima de 6,6% em USD e P/L ~9x em telecom defensiva.",
                "Alavancagem alta e crescimento lento de receita.", "DIVIDENDOS_USD"));
        list.add(stock("T", "AT&T Inc.", "Comunicação & Mídia", false,
                22.80, 2.20, 14.50, 1.11, 0.15, 2.85, 720,
                "Yield ~4,9% em USD com desalavancagem continua e expansao de fibra.",
                "Mercado maduro de telefonia movel nos EUA.", "DIVIDENDOS_USD"));
        list.add(stock("TMUS", "T-Mobile US Inc.", "Comunicação & Mídia", false,
                222.00, 9.60, 54.00, 3.52, 0.18, 2.45, 920,
                "Lider em crescimento de assinantes 5G nos EUA com forte caixa livre.",
                "Multiplo P/L superior aos pares de telecom."));
        list.add(stock("CHTR", "Charter Communications Inc.", "Comunicação & Mídia", false,
                352.00, 34.00, 108.00, 0.0, 0.30, 3.40, 410,
                "P/L ~10x em banda larga nos EUA com recompras agressivas.",
                "Endividamento elevado proximo ao teto da tese."));
        list.add(stock("EA", "Electronic Arts Inc.", "Comunicação & Mídia", false,
                148.00, 7.60, 28.50, 0.76, 0.26, -0.45, 280,
                "Franquias esportivas recorrentes (EA Sports FC, Madden) e caixa liquido.",
                "Dependencia de grandes lancamentos anuais."));
        list.add(stock("TTWO", "Take-Two Interactive Software", "Comunicação & Mídia", false,
                185.00, 4.90, 34.00, 0.0, 0.14, 1.80, 320,
                "Catalisador historico com lancamento de GTA VI.",
                "Multiplo elevado antes do ciclo de lancamento."));

        // =====================================================================
        // 10. STOCK_US — Utilities & Materiais (21)
        // =====================================================================
        list.add(stock("NEE", "NextEra Energy Inc.", "Utilities & Infra", false,
                73.00, 3.45, 24.50, 2.06, 0.14, 3.30, 680,
                "Dividend Aristocrat lider em geracao renovavel e Florida Power & Light.",
                "Sensibilidade a juros longos por capex intensivo.", "DIVIDENDOS_USD", "DIVIDEND_ARISTOCRAT"));
        list.add(stock("SO", "The Southern Company", "Utilities & Infra", false,
                84.00, 4.05, 30.20, 2.88, 0.13, 3.35, 390,
                "Concessionaria eletrica regulada defensiva com DY ~3,4% em USD.",
                "Endividamento tipico do setor eletrico.", "DIVIDENDOS_USD"));
        list.add(stock("DUK", "Duke Energy Corporation", "Utilities & Infra", false,
                108.00, 6.00, 62.00, 4.18, 0.10, 3.40, 380,
                "Yield ~3,9% em dolar com base de ativos regulados em estados em crescimento.",
                "Necessidade recorrente de capex em transmissao.", "DIVIDENDOS_USD"));
        list.add(stock("AEP", "American Electric Power Co.", "Utilities & Infra", false,
                93.00, 5.65, 50.00, 3.72, 0.11, 3.35, 290,
                "Maior rede de transmissao eletrica dos EUA com DY ~4,0%.",
                "Regulacao tarifaria estadual.", "DIVIDENDOS_USD"));
        list.add(stock("SRE", "Sempra", "Utilities & Infra", false,
                88.00, 4.75, 46.00, 2.48, 0.11, 3.30, 260,
                "Infraestrutura eletrica na California/Texas e terminais de GNL.",
                "Exposicao regulatoria na California.", "DIVIDENDOS_USD"));
        list.add(stock("D", "Dominion Energy Inc.", "Utilities & Infra", false,
                55.00, 2.95, 32.00, 2.67, 0.10, 3.40, 270,
                "Atende o maior polo de data centers dos EUA (Virginia) com DY ~4,85%.",
                "Payout elevado durante fase de transicao.", "DIVIDENDOS_USD"));
        list.add(stock("EXC", "Exelon Corporation", "Utilities & Infra", false,
                38.00, 2.50, 26.50, 1.52, 0.10, 3.35, 250,
                "Transmissao e distribuicao regulada pura com DY ~4,0% e P/L ~15x.",
                "Crescimento limitado a revisoes tarifarias.", "DIVIDENDOS_USD"));
        list.add(stock("XEL", "Xcel Energy Inc.", "Utilities & Infra", false,
                68.00, 3.55, 33.50, 2.19, 0.11, 3.35, 240,
                "Transicao acelerada para energia limpa e dividendos consistentes.",
                "Riscos climaticos e passivos de incendios.", "DIVIDENDOS_USD"));
        list.add(stock("ED", "Consolidated Edison Inc.", "Utilities & Infra", false,
                91.00, 5.30, 62.50, 3.32, 0.09, 3.35, 210,
                "Dividend King fornecendo energia para Nova York com DY ~3,65%.",
                "ROE regulado abaixo de 10%.", "DIVIDENDOS_USD", "DIVIDEND_KING"));
        list.add(stock("AWK", "American Water Works Co.", "Utilities & Infra", false,
                126.00, 5.30, 52.00, 3.06, 0.11, 3.30, 180,
                "Maior concessionaria privada de saneamento dos EUA com demanda perene.",
                "Multiplo P/L proximo de 24x."));
        list.add(stock("CEG", "Constellation Energy Corp.", "Utilities & Infra", false,
                232.00, 8.20, 40.00, 1.41, 0.21, 1.65, 680,
                "Maior frota nuclear dos EUA com contratos de longo prazo para data centers IA.",
                "Multiplo elevado apos forte valorizacao."));
        list.add(stock("LIN", "Linde plc", "Materiais", false,
                425.00, 15.60, 82.00, 5.56, 0.19, 1.35, 780,
                "Lider mundial em gases industriais com contratos take-or-pay e alta margem.",
                "Multiplo P/L ~27x.", "DIVIDEND_ARISTOCRAT"));
        list.add(stock("SHW", "The Sherwin-Williams Company", "Materiais", false,
                345.00, 11.40, 16.20, 2.86, 0.65, 2.05, 510,
                "Dividend Aristocrat lider em tintas e revestimentos na America do Norte.",
                "Sensivel ao volume de construcao e reformas.", "DIVIDEND_ARISTOCRAT"));
        list.add(stock("APD", "Air Products and Chemicals", "Materiais", false,
                298.00, 12.40, 72.00, 7.08, 0.17, 2.65, 360,
                "Dividend Aristocrat em gases industriais com DY ~2,4%.",
                "Capex pesado em projetos de hidrogenio limpo.", "DIVIDEND_ARISTOCRAT"));
        list.add(stock("ECL", "Ecolab Inc.", "Materiais", false,
                238.00, 6.70, 29.80, 2.60, 0.23, 2.10, 320,
                "Dividend Aristocrat em tratamento de agua e higiene industrial.",
                "Multiplo P/L acima de 35x.", "DIVIDEND_ARISTOCRAT"));
        list.add(stock("FCX", "Freeport-McMoRan Inc.", "Materiais", false,
                39.00, 1.65, 12.40, 0.60, 0.14, 0.65, 520,
                "Principal exposicao listada nos EUA ao cobre para eletrificacao e IA.",
                "Volatilidade do preco do cobre e risco operacional na Indonesia."));
        list.add(stock("NEM", "Newmont Corporation", "Materiais", false,
                38.50, 3.10, 26.20, 1.00, 0.12, 0.75, 420,
                "Maior mineradora de ouro do mundo com protecao em cenarios adversos.",
                "Inflacao de custos de extracao (AISC).", "DIVIDENDOS_USD"));
        list.add(stock("NUE", "Nucor Corporation", "Materiais", false,
                122.00, 9.20, 86.00, 2.16, 0.12, 0.35, 290,
                "Dividend King em siderurgia eletrica de baixo custo e balanco solido.",
                "Ciclicidade dos precos do aco nos EUA.", "DIVIDEND_KING"));
        list.add(stock("DOW", "Dow Inc.", "Materiais", false,
                41.00, 2.40, 26.50, 2.80, 0.10, 2.45, 280,
                "Yield alto acima de 6,8% em dolar em quimica basica global.",
                "Ciclo quimico global pressionado exige atencao ao payout.", "DIVIDENDOS_USD"));
        list.add(stock("DD", "DuPont de Nemours Inc.", "Materiais", false,
                77.00, 3.95, 56.00, 1.52, 0.08, 1.85, 240,
                "Materiais especializados para eletronica, agua e protecao.",
                "ROE baixo durante separacao de negocios."));
        list.add(stock("PPG", "PPG Industries Inc.", "Materiais", false,
                121.00, 8.15, 34.00, 2.72, 0.24, 1.75, 210,
                "Dividend King em tintas industriais e automotivas com P/L ~15x.",
                "Exposicao a desaceleracao industrial europeia.", "DIVIDEND_KING"));

        // =====================================================================
        // 11. ETF_US — ETFs Globais / EUA (55)
        // =====================================================================
        // Indice EUA
        list.add(etf("VOO", "Vanguard S&P 500 ETF", "ETF Índice EUA",
                548.00, 7.05, 3100,
                "Exposicao diversificada as 500 maiores empresas dos EUA (taxa 0,03%).",
                "Volatilidade tipica de renda variavel global.", "ETF_INDICE"));
        list.add(etf("IVV", "iShares Core S&P 500 ETF", "ETF Índice EUA",
                598.00, 7.60, 3400,
                "Replica o S&P 500 com altissima liquidez e taxa de 0,03%.",
                "Risco cambial e de mercado acionario dos EUA.", "ETF_INDICE"));
        list.add(etf("SPY", "SPDR S&P 500 ETF Trust", "ETF Índice EUA",
                595.00, 7.15, 28000,
                "ETF mais liquido do planeta replicando o S&P 500 (taxa 0,09%).",
                "Taxa ligeiramente superior a VOO/IVV para buy-and-hold.", "ETF_INDICE"));
        list.add(etf("SPLG", "SPDR Portfolio S&P 500 ETF", "ETF Índice EUA",
                69.50, 0.88, 420,
                "Cota acessivel para S&P 500 com taxa ultrabaixa de 0,02%.",
                "Volatilidade do mercado acionario americano.", "ETF_INDICE"));
        list.add(etf("VTI", "Vanguard Total Stock Market ETF", "ETF Índice EUA",
                294.00, 3.85, 1100,
                "Todo o mercado acionario americano (~3.600 empresas: large, mid e small caps).",
                "Baixo yield de dividendos correntes.", "ETF_INDICE"));
        list.add(etf("QQQ", "Invesco QQQ Trust (Nasdaq-100)", "ETF Tecnologia & IA",
                524.00, 3.05, 16000,
                "Foco nas 100 maiores empresas nao financeiras da Nasdaq (Big Tech & IA).",
                "Maior concentracao setorial e volatilidade.", "BIG_TECH", "ETF_INDICE"));
        list.add(etf("QQQM", "Invesco NASDAQ 100 ETF", "ETF Tecnologia & IA",
                215.00, 1.32, 480,
                "Versao buy-and-hold do QQQ com taxa menor (0,15%) e cota acessivel.",
                "Concentracao elevada em tecnologia americana.", "BIG_TECH", "ETF_INDICE"));
        list.add(etf("DIA", "SPDR Dow Jones Industrial Average", "ETF Índice EUA",
                432.00, 7.10, 1400,
                "30 blue chips tradicionais dos EUA com distribuicao mensal.",
                "Menor diversificacao (apenas 30 empresas).", "ETF_INDICE"));
        list.add(etf("IWM", "iShares Russell 2000 ETF", "ETF Índice EUA",
                224.00, 2.55, 6500,
                "Ampla exposicao a 2.000 small caps americanas.",
                "Maior sensibilidade a juros e ciclos economicos.", "ETF_INDICE"));
        list.add(etf("VO", "Vanguard Mid-Cap ETF", "ETF Índice EUA",
                268.00, 4.10, 240,
                "Empresas americanas de medio porte com taxa de 0,04%.",
                "Volatilidade intermediaria entre large e small caps.", "ETF_INDICE"));
        list.add(etf("VB", "Vanguard Small-Cap ETF", "ETF Índice EUA",
                242.00, 3.55, 220,
                "Cesta diversificada de small caps dos EUA com taxa de 0,05%.",
                "Maior oscilacao em cenarios de desaceleracao.", "ETF_INDICE"));
        list.add(etf("RSP", "Invesco S&P 500 Equal Weight ETF", "ETF Índice EUA",
                178.00, 2.95, 920,
                "S&P 500 com pesos iguais (0,2% por acao), reduzindo concentracao em Big Tech.",
                "Taxa de 0,20% e menor captura em ralis concentrados de IA.", "ETF_INDICE"));
        list.add(etf("VUG", "Vanguard Growth ETF", "ETF Tecnologia & IA",
                415.00, 2.05, 580,
                "Large caps americanas de alto crescimento com taxa de 0,04%.",
                "Sensibilidade a juros longos e baixo dividend yield.", "BIG_TECH"));
        list.add(etf("VTV", "Vanguard Value ETF", "ETF Índice EUA",
                172.00, 3.85, 420,
                "Large caps americanas de valor (financeiro, saude, industria) taxa 0,04%.",
                "Menor exposicao a tecnologia de alto crescimento."));

        // Global & Internacional
        list.add(etf("VT", "Vanguard Total World Stock ETF", "ETF Global",
                118.00, 2.25, 380,
                "Diversificacao global completa em mais de 9.800 empresas (EUA + mundo).",
                "Menor exposicao relativa a big techs que o S&P 500.", "ETF_INDICE"));
        list.add(etf("VXUS", "Vanguard Total International Stock ETF", "ETF Global",
                61.50, 1.92, 260,
                "Acoes globais fora dos EUA (Europa, Japao e emergentes) com DY > 3%.",
                "Risco cambial de multiplas moedas alem do dolar.", "DIVIDENDOS_USD"));
        list.add(etf("VEA", "Vanguard FTSE Developed Markets ETF", "ETF Global",
                49.50, 1.55, 540,
                "Mercados desenvolvidos fora dos EUA (Europa, Japao, Canada, Australia).",
                "Crescimento economico historicamente menor que os EUA.", "DIVIDENDOS_USD"));
        list.add(etf("VWO", "Vanguard FTSE Emerging Markets ETF", "ETF Global",
                45.20, 1.48, 420,
                "Acoes de mercados emergentes (Taiwan, India, China, Brasil) taxa 0,08%.",
                "Maior volatilidade politica e cambial.", "DIVIDENDOS_USD"));
        list.add(etf("EFA", "iShares MSCI EAFE ETF", "ETF Global",
                77.50, 2.38, 1100,
                "Benchmark tradicional de bolsas desenvolvidas fora da America do Norte.",
                "Taxa de 0,32% superior ao VEA.", "DIVIDENDOS_USD"));
        list.add(etf("ACWI", "iShares MSCI ACWI ETF", "ETF Global",
                119.00, 2.05, 450,
                "Replica o indice global MSCI All Country World em um unico ETF.",
                "Taxa de 0,32% acima do VT."));

        // Dividendos & Renda USD
        list.add(etf("SCHD", "Schwab U.S. Dividend Equity ETF", "ETF Dividendos USD",
                28.20, 1.00, 420,
                "100 pagadoras consistentes de dividendos em USD com filtro de qualidade (taxa 0,06%).",
                "Retencao de 30% na fonte para nao residentes nos EUA.", "DIVIDENDOS_USD"));
        list.add(etf("VIG", "Vanguard Dividend Appreciation ETF", "ETF Dividendos USD",
                198.00, 3.45, 290,
                "Empresas com 10+ anos consecutivos de alta de dividendos (taxa 0,06%).",
                "Yield corrente menor que ETFs de dividendos altos.", "DIVIDENDOS_USD"));
        list.add(etf("VYM", "Vanguard High Dividend Yield ETF", "ETF Dividendos USD",
                130.00, 3.70, 240,
                "Cesta ampla (~500 empresas) focada em alto dividend yield nos EUA.",
                "Menor exposicao a tecnologia e crescimento.", "DIVIDENDOS_USD"));
        list.add(etf("DGRO", "iShares Core Dividend Growth ETF", "ETF Dividendos USD",
                62.50, 1.45, 190,
                "Empresas com 5+ anos de crescimento de dividendos e payout sustentavel.",
                "Yield inicial moderado (~2,3%).", "DIVIDENDOS_USD"));
        list.add(etf("NOBL", "ProShares S&P 500 Dividend Aristocrats", "ETF Dividendos USD",
                104.00, 2.18, 95,
                "Apenas empresas do S&P 500 com 25+ anos seguidos aumentando dividendos.",
                "Taxa de administracao de 0,35%.", "DIVIDENDOS_USD"));
        list.add(etf("HDV", "iShares Core High Dividend ETF", "ETF Dividendos USD",
                116.00, 4.15, 110,
                "75 empresas americanas de alto dividendo com filtro de solidez financeira.",
                "Concentracao em energia, saude e consumo basico.", "DIVIDENDOS_USD"));
        list.add(etf("DVY", "iShares Select Dividend ETF", "ETF Dividendos USD",
                134.00, 4.65, 125,
                "100 pagadoras historicas de dividendos com forte peso em utilities e bancos.",
                "Taxa de 0,38% e maior sensibilidade a juros.", "DIVIDENDOS_USD"));
        list.add(etf("JEPI", "JPMorgan Equity Premium Income ETF", "ETF Dividendos USD",
                58.00, 4.30, 210,
                "Renda mensal elevada em USD via acoes defensivas + covered calls.",
                "Teto de valorizacao em fortes ralis de bolsa.", "DIVIDENDOS_USD", "RENDA_MENSAL"));
        list.add(etf("JEPQ", "JPMorgan Nasdaq Equity Premium Income", "ETF Dividendos USD",
                56.50, 5.20, 240,
                "Renda mensal em USD combinando Nasdaq-100 com venda de opcoes.",
                "Limita ganhos em fortes altas de tecnologia.", "DIVIDENDOS_USD", "BIG_TECH", "RENDA_MENSAL"));
        list.add(etf("SPYD", "SPDR Portfolio S&P 500 High Dividend", "ETF Dividendos USD",
                43.50, 1.88, 90,
                "80 maiores pagadoras de dividendos do S&P 500 com pesos iguais (taxa 0,07%).",
                "Sem filtro profundo de crescimento de lucros.", "DIVIDENDOS_USD"));
        list.add(etf("SDY", "SPDR S&P Dividend ETF", "ETF Dividendos USD",
                136.00, 3.45, 95,
                "Empresas do S&P 1500 com 20+ anos seguidos aumentando dividendos.",
                "Taxa de 0,35%.", "DIVIDENDOS_USD"));

        // Setoriais, Semicondutores & REIT ETF
        list.add(etf("VNQ", "Vanguard Real Estate ETF (REITs)", "ETF Setorial & REITs",
                90.00, 3.62, 490,
                "Ampla cesta de REITs americanos com taxa de 0,13% e liquidez institucional.",
                "Sensivel as taxas de juros longos dos Treasuries.", "DIVIDENDOS_USD"));
        list.add(etf("SOXX", "iShares Semiconductor ETF", "ETF Tecnologia & IA",
                222.00, 1.65, 950,
                "Cesta focada nas 30 maiores empresas de semicondutores dos EUA.",
                "Alta volatilidade ciclica e concentracao setorial.", "BIG_TECH"));
        list.add(etf("SMH", "VanEck Semiconductor ETF", "ETF Tecnologia & IA",
                248.00, 1.15, 1950,
                "Exposicao concentrada nos lideres globais de chips de IA (NVDA, TSM, AVGO).",
                "Elevada concentracao nas 3 maiores posicoes.", "BIG_TECH"));
        list.add(etf("XLK", "Technology Select Sector SPDR", "ETF Tecnologia & IA",
                235.00, 1.48, 1300,
                "Setor de tecnologia do S&P 500 (Apple, Microsoft, NVIDIA) taxa 0,09%.",
                "Alta concentracao nas maiores Big Techs.", "BIG_TECH"));
        list.add(etf("XLF", "Financial Select Sector SPDR", "ETF Setorial & REITs",
                49.00, 0.72, 1800,
                "Principais bancos, seguradoras e redes de pagamento do S&P 500.",
                "Ciclo de credito e curva de juros americana."));
        list.add(etf("XLV", "Health Care Select Sector SPDR", "ETF Setorial & REITs",
                142.00, 2.25, 1100,
                "Setor defensivo de saude do S&P 500 (pharma, planos, medtech).",
                "Risco regulatorio de precificacao de medicamentos."));
        list.add(etf("XLE", "Energy Select Sector SPDR", "ETF Setorial & REITs",
                88.00, 2.95, 1450,
                "Principais petroliferas e midstream do S&P 500 com DY > 3,3%.",
                "Correlacao direta com o preco do petroleo.", "DIVIDENDOS_USD"));
        list.add(etf("XLP", "Consumer Staples Select Sector SPDR", "ETF Setorial & REITs",
                80.50, 2.15, 890,
                "Consumo basico defensivo (Costco, Walmart, P&G, Coca-Cola).",
                "Menor potencial de valorizacao em bull markets de tech."));
        list.add(etf("XLI", "Industrial Select Sector SPDR", "ETF Setorial & REITs",
                136.00, 1.92, 1150,
                "Lideres industriais, defesa e infraestrutura dos EUA.",
                "Ciclicidade da atividade manufatureira."));
        list.add(etf("XLY", "Consumer Discretionary Select SPDR", "ETF Setorial & REITs",
                226.00, 1.65, 920,
                "Consumo discricionario liderado por Amazon, Tesla e Home Depot.",
                "Alta concentracao em AMZN e TSLA."));
        list.add(etf("XLU", "Utilities Select Sector SPDR", "ETF Setorial & REITs",
                77.50, 2.38, 950,
                "Utilities eletricas reguladas com DY > 3% e demanda de data centers.",
                "Sensivel a abertura das taxas dos Treasuries.", "DIVIDENDOS_USD"));
        list.add(etf("XLRE", "Real Estate Select Sector SPDR", "ETF Setorial & REITs",
                42.00, 1.42, 260,
                "Principais REITs integrantes do S&P 500 com taxa de 0,09%.",
                "Exposicao a juros longos.", "DIVIDENDOS_USD"));
        list.add(etf("XLC", "Communication Services Select SPDR", "ETF Tecnologia & IA",
                98.00, 0.92, 460,
                "Meta, Alphabet, Netflix e grandes operadoras de telecom.",
                "Alta concentracao em META e GOOGL.", "BIG_TECH"));
        list.add(etf("XLB", "Materials Select Sector SPDR", "ETF Setorial & REITs",
                89.00, 1.75, 420,
                "Gases industriais, quimicos e mineracao do S&P 500.",
                "Sensivel ao ciclo de commodities globais."));
        list.add(etf("BOTZ", "Global X Robotics & AI ETF", "ETF Tecnologia & IA",
                33.50, 0.08, 90,
                "Exposicao tematica global a robotica industrial e inteligencia artificial.",
                "Taxa mais alta (0,68%) e alta volatilidade.", "BIG_TECH"));

        // Renda Fixa, Treasuries & Ouro
        list.add(etf("SGOV", "iShares 0-3 Month Treasury Bond ETF", "ETF Renda Fixa & Tesouro",
                100.40, 4.65, 950,
                "Caixa soberano em dolar (T-Bills curtos) com baixissima volatilidade.",
                "Rendimento acompanha cortes de juros do Fed.", "DIVIDENDOS_USD", "ETF_RENDA_FIXA", "RENDA_MENSAL"));
        list.add(etf("BIL", "SPDR Bloomberg 1-3 Month T-Bill ETF", "ETF Renda Fixa & Tesouro",
                91.50, 4.20, 1100,
                "Reserva de liquidez soberana em T-Bills americanos.",
                "Retorno cai em ciclos de flexibilizacao monetaria.", "DIVIDENDOS_USD", "ETF_RENDA_FIXA", "RENDA_MENSAL"));
        list.add(etf("SHY", "iShares 1-3 Year Treasury Bond ETF", "ETF Renda Fixa & Tesouro",
                82.00, 3.25, 390,
                "Treasuries curtos de 1 a 3 anos para protecao de capital em USD.",
                "Pequena marcacao a mercado frente a T-Bills.", "DIVIDENDOS_USD", "ETF_RENDA_FIXA"));
        list.add(etf("IEF", "iShares 7-10 Year Treasury Bond ETF", "ETF Renda Fixa & Tesouro",
                93.50, 3.45, 720,
                "Exposicao direta ao miolo da curva americana (Treasury 7-10Y).",
                "Volatilidade relevante se juros longos subirem.", "DIVIDENDOS_USD", "ETF_RENDA_FIXA"));
        list.add(etf("TLT", "iShares 20+ Year Treasury Bond ETF", "ETF Renda Fixa & Tesouro",
                89.00, 3.65, 3400,
                "Treasuries longos (>20 anos) com forte ganho em quedas de juros.",
                "Alta duracao (~16 anos) provoca quedas fortes se juros abrirem.", "DIVIDENDOS_USD", "ETF_RENDA_FIXA"));
        list.add(etf("BND", "Vanguard Total Bond Market ETF", "ETF Renda Fixa & Tesouro",
                72.80, 2.72, 480,
                "Renda fixa investment grade diversificada nos EUA (taxa 0,03%).",
                "Sensibilidade a abertura de juros longos.", "DIVIDENDOS_USD", "ETF_RENDA_FIXA"));
        list.add(etf("AGG", "iShares Core U.S. Aggregate Bond ETF", "ETF Renda Fixa & Tesouro",
                97.50, 3.55, 860,
                "Replica o indice Bloomberg US Aggregate Bond (Treasuries + corporativos IG).",
                "Risco de duracao em cenarios inflacionarios.", "DIVIDENDOS_USD", "ETF_RENDA_FIXA"));
        list.add(etf("LQD", "iShares iBoxx Investment Grade Corp", "ETF Renda Fixa & Tesouro",
                107.50, 4.75, 2200,
                "Titulos corporativos grau de investimento com yield ~4,4% mensal.",
                "Exposicao simultanea a duracao e spreads de credito.", "DIVIDENDOS_USD", "ETF_RENDA_FIXA"));
        list.add(etf("HYG", "iShares iBoxx High Yield Corporate", "ETF Renda Fixa & Tesouro",
                78.80, 4.65, 2600,
                "Credito corporativo high yield nos EUA com yield ~5,9% em USD.",
                "Maior correlacao com acoes em recessoes.", "DIVIDENDOS_USD", "ETF_RENDA_FIXA"));
        list.add(etf("TIP", "iShares TIPS Bond ETF", "ETF Renda Fixa & Tesouro",
                107.00, 3.60, 320,
                "Titulos soberanos dos EUA indexados a inflacao americana (CPI).",
                "Oscilacao por juros reais americanos.", "DIVIDENDOS_USD", "ETF_RENDA_FIXA"));
        list.add(etf("GLD", "SPDR Gold Shares", "ETF Ouro & Proteção",
                244.00, 0.0, 1850,
                "Maior ETF lastreado em ouro fisico para protecao monetaria global.",
                "Nao gera fluxo de caixa nem dividendos."));
        list.add(etf("IAU", "iShares Gold Trust", "ETF Ouro & Proteção",
                49.80, 0.0, 380,
                "Exposicao fisica ao ouro com taxa menor (0,25%) que o GLD.",
                "Sem geracao de renda passiva."));
        list.add(etf("SLV", "iShares Silver Trust", "ETF Ouro & Proteção",
                27.50, 0.0, 520,
                "Exposicao direta a prata fisica (metal precioso e industrial).",
                "Volatilidade significativamente maior que o ouro."));

        // =====================================================================
        // 12. REIT_US — REITs Consolidados (40)
        // =====================================================================
        list.add(reit("O", "Realty Income Corporation", "REIT Varejo & Net Lease", false,
                55.50, 1.35, 45.20, 3.17, 0.04, 5.40, 260,
                "Dividendos mensais em dolar com mais de 15.000 imoveis triple-net.",
                "Sensibilidade a juros longos do Treasury 10Y.", "RENDA_MENSAL", "DIVIDEND_ARISTOCRAT"));
        list.add(reit("VICI", "VICI Properties Inc.", "REIT Lazer & Shopping", false,
                30.50, 2.60, 24.80, 1.73, 0.10, 5.40, 210,
                "Contratos triple-net indexados a inflacao e spread positivo vs Treasury.",
                "Concentracao em grandes operadores de cassinos/lazer."));
        list.add(reit("PLD", "Prologis Inc.", "REIT Logística & Industrial", false,
                112.00, 3.60, 58.00, 3.84, 0.07, 4.80, 380,
                "Maior REIT de galpoes logisticos do mundo com balanco grau A.",
                "Multiplo P/VP ~1,9x e yield abaixo de 4,2%."));
        list.add(reit("AMT", "American Tower Corporation", "REIT Data Centers & Torres", false,
                195.00, 6.20, 11.50, 6.48, 0.55, 5.00, 420,
                "Torres de telecomunicacao globais com contratos de longo prazo.",
                "Alavancagem relevante e yield abaixo do Treasury."));
        list.add(reit("EQIX", "Equinix Inc.", "REIT Data Centers & Torres", false,
                935.00, 11.80, 148.00, 17.04, 0.08, 3.80, 520,
                "Lider global absoluta em data centers de interconexao e nuvem.",
                "P/VP muito elevado e yield abaixo de 2%."));
        list.add(reit("SPG", "Simon Property Group Inc.", "REIT Lazer & Shopping", false,
                172.00, 7.10, 9.50, 8.20, 0.65, 5.20, 240,
                "Maior operadora de shoppings classe A e outlets dos EUA (DY ~4,8%).",
                "Exposicao ao varejo fisico discricionario."));
        list.add(reit("PSA", "Public Storage", "REIT Self-Storage & Saúde", false,
                305.00, 10.60, 56.00, 12.00, 0.19, 3.90, 260,
                "Lider em self-storage nos EUA com balanco conservador e DY ~3,9%.",
                "P/VP elevado por imoveis antigos depreciados."));
        list.add(reit("DLR", "Digital Realty Trust Inc.", "REIT Data Centers & Torres", false,
                178.00, 2.40, 63.00, 4.88, 0.05, 5.40, 310,
                "Data centers globais impulsionados por demanda de IA e hyperscalers.",
                "Multiplo P/VP > 2,8x e capex intensivo."));
        list.add(reit("CCI", "Crown Castle Inc.", "REIT Data Centers & Torres", false,
                95.00, 3.20, 15.20, 6.26, 0.21, 5.90, 290,
                "Torres 5G 100% nos EUA com yield elevado acima de 6,5%.",
                "Revisao estrategica do segmento de fibra e payout apertado."));
        list.add(reit("AVB", "AvalonBay Communities Inc.", "REIT Residencial", false,
                222.00, 6.80, 84.00, 6.80, 0.08, 4.20, 180,
                "Apartamentos de alto padrao em regioes costeiras com baixa divida.",
                "Yield ~3,1% abaixo do Treasury 10Y."));
        list.add(reit("EQR", "Equity Residential", "REIT Residencial", false,
                72.00, 2.40, 29.80, 2.70, 0.08, 4.40, 150,
                "Portifolio residencial urbano resiliente com ocupacao acima de 96%.",
                "Oferta nova pontual em mercados do Sunbelt."));
        list.add(reit("WELL", "Welltower Inc.", "REIT Self-Storage & Saúde", false,
                128.00, 1.85, 51.00, 2.68, 0.04, 3.80, 340,
                "Beneficiario secular do envelhecimento populacional (senior housing).",
                "P/VP acima de 2,5x e yield ~2,1%."));
        list.add(reit("EXR", "Extra Space Storage Inc.", "REIT Self-Storage & Saúde", false,
                156.00, 4.30, 67.00, 6.48, 0.07, 5.10, 170,
                "Escala em self-storage pos-fusao Life Storage com DY ~4,15%.",
                "Normalizacao de alugueis apos pico pos-pandemia."));
        list.add(reit("ADC", "Agree Realty Corporation", "REIT Varejo & Net Lease", false,
                72.00, 1.95, 54.00, 3.04, 0.04, 4.80, 110,
                "Dividendos mensais com inquilinos investment grade (Walmart, Tractor Supply).",
                "Spread curto frente ao Treasury 10Y.", "RENDA_MENSAL"));
        list.add(reit("STAG", "STAG Industrial Inc.", "REIT Logística & Industrial", false,
                35.80, 1.25, 22.10, 1.48, 0.06, 5.00, 85,
                "Galpoes industriais diversificados com pagamento mensal em dolar.",
                "Spread curto frente ao Treasury 10Y.", "RENDA_MENSAL"));
        list.add(reit("MAIN", "Main Street Capital Corp.", "BDC & Renda Mensal", true,
                56.00, 4.10, 30.60, 4.14, 0.15, 0.0, 45,
                "Pagamento mensal + extras em USD com historico forte de credito.",
                "Negocia com agio relevante sobre valor patrimonial.", "RENDA_MENSAL"));
        list.add(reit("WPC", "W. P. Carey Inc.", "REIT Varejo & Net Lease", false,
                56.00, 2.65, 40.50, 3.52, 0.07, 5.50, 95,
                "Contratos net-lease industriais/armazens indexados ao CPI e DY ~6,3%.",
                "Reajuste de dividendo apos saida do segmento de escritorios."));
        list.add(reit("NNN", "NNN REIT Inc.", "REIT Varejo & Net Lease", false,
                41.50, 2.05, 24.50, 2.32, 0.08, 5.50, 90,
                "35+ anos seguidos aumentando dividendos em USD com yield ~5,6%.",
                "Exposicao a varejo de conveniencia e servicos.", "DIVIDEND_ARISTOCRAT"));
        list.add(reit("MAA", "Mid-America Apartment Communities", "REIT Residencial", false,
                156.00, 4.80, 53.00, 6.06, 0.09, 3.80, 130,
                "Apartamentos no Sunbelt com balanco conservador e DY ~3,9%.",
                "Nova oferta residencial pressionando reajustes no curto prazo."));
        list.add(reit("ESS", "Essex Property Trust Inc.", "REIT Residencial", false,
                288.00, 9.60, 90.00, 9.80, 0.11, 5.40, 110,
                "Dividend Aristocrat residencial focado na costa oeste dos EUA.",
                "Regulacao de alugueis na California.", "DIVIDEND_ARISTOCRAT"));
        list.add(reit("FRT", "Federal Realty Investment Trust", "REIT Varejo & Net Lease", false,
                112.00, 3.20, 35.50, 4.40, 0.09, 5.70, 75,
                "Unico REIT Dividend King (56+ anos aumentando dividendos em USD).",
                "P/VP acima de 3x por depreciacao contabil historica.", "DIVIDEND_KING"));
        list.add(reit("KIM", "Kimco Realty Corporation", "REIT Varejo & Net Lease", false,
                23.50, 0.90, 16.40, 1.00, 0.06, 5.40, 115,
                "Centros comerciais ancorados em supermercados com alta ocupacao.",
                "Yield ~4,25% proximo ao Treasury 10Y."));
        list.add(reit("REG", "Regency Centers Corporation", "REIT Varejo & Net Lease", false,
                74.00, 2.15, 36.20, 2.82, 0.06, 5.20, 85,
                "Strip centers premium ancorados em mercados em bairros de alta renda.",
                "Yield ~3,8% abaixo do Treasury 10Y."));
        list.add(reit("BXP", "BXP Inc. (Boston Properties)", "REIT Escritórios", false,
                75.00, 2.40, 37.00, 3.92, 0.07, 7.20, 110,
                "Lajes corporativas AAA em Boston, NY e SF com yield ~5,2%.",
                "Desafios estruturais de ocupacao em escritorios e divida alta."));
        list.add(reit("VTR", "Ventas Inc.", "REIT Self-Storage & Saúde", false,
                60.00, 1.15, 25.00, 1.80, 0.05, 6.20, 160,
                "Portifolio de residencias senior e laboratorios de pesquisa medica.",
                "Yield ~3,0% e alavancagem acima de 6x."));
        list.add(reit("OHI", "Omega Healthcare Investors", "REIT Self-Storage & Saúde", false,
                38.50, 1.65, 16.80, 2.68, 0.10, 4.90, 95,
                "Yield atrativo ~7,0% em USD com foco em casas de cuidados de longo prazo.",
                "Risco de credito de operadores inquilinos."));
        list.add(reit("SBAC", "SBA Communications Corp.", "REIT Data Centers & Torres", false,
                206.00, 6.10, -45.00, 3.92, 0.30, 6.30, 165,
                "Operadora pura de torres sem fio com contratos de reajuste automatico.",
                "Patrimonio liquido negativo por recompras e yield baixo (~1,9%)."));
        list.add(reit("IRM", "Iron Mountain Incorporated", "REIT Data Centers & Torres", false,
                106.00, 1.85, 3.20, 2.86, 0.45, 5.10, 190,
                "Custodia fisica previsivel financiando expansao em data centers.",
                "Multiplo esticado apos forte rali."));
        list.add(reit("INVH", "Invitation Homes Inc.", "REIT Residencial", false,
                32.50, 0.85, 16.60, 1.16, 0.05, 5.40, 140,
                "Maior REIT de casas unifamiliares para aluguel nos EUA.",
                "Debate regulatorio sobre proprietarios institucionais."));
        list.add(reit("SUI", "Sun Communities Inc.", "REIT Residencial", false,
                125.00, 2.40, 61.00, 3.76, 0.04, 6.00, 105,
                "Comunidades de casas manufaturadas, resorts de RV e marinas.",
                "Alavancagem em reducao e yield ~3,0%."));
        list.add(reit("ELS", "Equity LifeStyle Properties", "REIT Residencial", false,
                67.50, 1.95, 8.80, 1.91, 0.22, 4.90, 75,
                "Historico defensivo em comunidades residenciais e lazer.",
                "Yield ~2,8% abaixo do Treasury 10Y."));
        list.add(reit("CUBE", "CubeSmart", "REIT Self-Storage & Saúde", false,
                44.00, 1.85, 13.00, 2.08, 0.14, 4.20, 75,
                "Self-storage urbano com balanco solido e yield ~4,7%.",
                "Crescimento moderado de alugueis no curto prazo."));
        list.add(reit("REXR", "Rexford Industrial Realty", "REIT Logística & Industrial", false,
                40.00, 1.25, 37.80, 1.67, 0.04, 4.50, 95,
                "Galpoes industriais no sul da California negociando proximo ao VP (P/VP ~1,06x).",
                "Exposicao geografica concentrada na California."));
        list.add(reit("CPT", "Camden Property Trust", "REIT Residencial", false,
                116.00, 2.60, 44.50, 4.12, 0.06, 4.00, 90,
                "Apartamentos no Sunbelt com baixa divida e ocupacao estavel.",
                "Yield ~3,55% abaixo do Treasury."));
        list.add(reit("UDR", "UDR Inc.", "REIT Residencial", false,
                43.50, 0.95, 11.20, 1.70, 0.08, 5.60, 95,
                "Portifolio diversificado de apartamentos nos EUA com DY ~3,9%.",
                "Alavancagem moderada."));
        list.add(reit("HST", "Host Hotels & Resorts Inc.", "REIT Lazer & Shopping", false,
                17.80, 1.10, 9.80, 0.90, 0.11, 2.80, 130,
                "Maior REIT hoteleiro de luxo nos EUA com baixa alavancagem e DY ~5,1%.",
                "Receita hoteleira ciclica em desaceleracoes."));
        list.add(reit("GLPI", "Gaming and Leisure Properties", "REIT Lazer & Shopping", false,
                48.50, 2.90, 16.50, 3.04, 0.18, 4.80, 95,
                "Contratos triple-net de cassinos regionais com yield ~6,3% em USD.",
                "Concentracao setorial em operadores de jogos."));
        list.add(reit("EPR", "EPR Properties", "REIT Lazer & Shopping", false,
                45.00, 2.75, 31.80, 3.42, 0.09, 5.20, 55,
                "Imoveis experienciais pagando dividendos mensais com DY ~7,6% em USD.",
                "Exposicao relevante a redes de cinema.", "RENDA_MENSAL"));
        list.add(reit("ARE", "Alexandria Real Estate Equities", "REIT Escritórios", false,
                100.00, 2.60, 108.00, 5.28, 0.03, 5.20, 165,
                "Campi de laboratorios de biotecnologia AAA negociando abaixo do VP (DY ~5,3%).",
                "Oferta temporaria de espacos de laboratorio em Boston/SF."));
        list.add(reit("BRX", "Brixmor Property Group Inc.", "REIT Varejo & Net Lease", false,
                28.00, 1.10, 9.80, 1.15, 0.11, 5.50, 75,
                "Centros comerciais a ceu aberto com spreads positivos de renovacao.",
                "Yield ~4,1% proximo ao Treasury."));

        return List.copyOf(list);
    }

    private static final List<GlobalSeed> SEEDS = buildUniverse();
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

    public static Set<String> tagsFor(String ticker) {
        return find(ticker).map(GlobalSeed::tags).orElse(Set.of());
    }
}
