package com.pricecompare.pricecompare_backend.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;

public record AssistantChatRequest(
        @Size(max = 200)
        String currentQuery,
        List<ChatMessage> history,
        @NotBlank(message = "Message cannot be empty")
        @Size(max = 1000, message = "Message cannot exceed 1000 characters")
        String message,
        String resolvedCategory,
        List<String> targetSpecKeys,
        Map<String, String> knownSpecs
) {
    public AssistantChatRequest(
            String currentQuery,
            List<ChatMessage> history,
            String message,
            String resolvedCategory,
            List<String> targetSpecKeys
    ) {
        this(currentQuery, history, message, resolvedCategory, targetSpecKeys, Map.of());
    }

    public record ChatMessage(String role, String content) {}
}
