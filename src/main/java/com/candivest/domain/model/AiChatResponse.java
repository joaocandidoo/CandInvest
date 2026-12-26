package com.candivest.domain.model;

import java.util.List;

public record AiChatResponse(
        String answer,
        String engineMode,
        String contextTicker,
        String interactionId,
        boolean cached,
        List<String> toolsUsed
) {
}
