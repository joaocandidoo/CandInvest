package com.candivest.domain.model;

public record AiChatRequest(
        String question,
        String ticker,
        String previousInteractionId,
        String sessionId
) {
    public AiChatRequest(String question, String ticker, String previousInteractionId) {
        this(question, ticker, previousInteractionId, "default");
    }
}
