package com.pricecompare.pricecompare_backend.dto.response;

import java.util.List;
import java.util.Map;

public record AssistantChatResponse(
        String reply,
        boolean readyToSearch,
        String refinedQuery,
        List<String> suggestedReplies,
        Map<String, String> collectedSpecs,
        Integer expectedQuantity,
        String deliveryLocation,
        String expectedDeliveryDate
) {
    public AssistantChatResponse(
            String reply,
            boolean readyToSearch,
            String refinedQuery,
            List<String> suggestedReplies,
            Map<String, String> collectedSpecs
    ) {
        this(reply, readyToSearch, refinedQuery, suggestedReplies, collectedSpecs, null, null, null);
    }
}
