package com.candivest.domain.model;

public record PdfAnalysisResponse(
        ExtractedFundamentals extracted,
        QualitativeRedFlags redFlags,
        String engineMode,
        boolean cached,
        String disclaimer
) {
}
