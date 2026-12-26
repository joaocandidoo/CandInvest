package com.candivest.domain.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "tese")
public record ThesisConfig(
        Macro macro,
        Pesos pesos,
        Acoes acoes,
        Fiis fiis,
        Semaforo semaforo,
        Carteira carteira
) {
    public record Macro(
            double ntnbReal,
            double selicNominal,
            double ipcaAnual,
            double aporteMensalPadrao
    ) {}

    public record Pesos(
            int dividendos,
            int seguranca,
            int valuation,
            int qualidade
    ) {}

    public record Acoes(
            double bazinPisoDy,
            double margemSegurancaMinima,
            double margemSegurancaIdeal,
            double roeMinimo,
            double roeIdeal,
            double dividaEbitdaIdeal,
            double dividaEbitdaAceitavel,
            double dividaEbitdaBloqueio,
            double liquidezCorrenteMinima,
            double payoutMinimo,
            double payoutMaximo,
            int piotroskiBloqueio,
            double altmanZBloqueio
    ) {}

    public record Fiis(
            double pvpMaxTijolo,
            double pvpMaxPapel,
            double spreadNtnbMinimo,
            double spreadNtnbIdeal,
            double liquidezDiariaMinima,
            double vacanciaMaxima,
            double maiorInquilinoMax
    ) {}

    public record Semaforo(
            int notaComprar,
            int notaAguardar,
            int notaEvitar
    ) {}

    public record Carteira(
            double tetoPorAtivo,
            double tetoPorSetor
    ) {}
}
