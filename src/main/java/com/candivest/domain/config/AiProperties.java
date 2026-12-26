package com.candivest.domain.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "candivest.ai")
public record AiProperties(
        String apiKey,
        String localConfigFile,
        String interactionsUrl,
        String decisionsUrl,
        String apiRevision,
        String model,
        String fallbackLiteModel,
        String decisionModel,
        long cacheTtlHours,
        double redFlagThreshold,
        Prompts prompts
) {
    public record Prompts(
            String copilotSystem,
            String explainSystem,
            String pdfExtractPrompt,
            String redFlagCredit,
            String redFlagRegulatory,
            String redFlagDilution
    ) {}

    public boolean hasApiKey() {
        return apiKey != null && !apiKey.isBlank();
    }
}
