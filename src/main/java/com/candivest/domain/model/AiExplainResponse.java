package com.candivest.domain.model;

public record AiExplainResponse(
        String report,
        String engineMode,
        boolean cached,
        String generatedAt
) {
}
