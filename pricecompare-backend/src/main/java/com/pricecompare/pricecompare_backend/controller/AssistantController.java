package com.pricecompare.pricecompare_backend.controller;

import com.pricecompare.pricecompare_backend.dto.request.AssistantChatRequest;
import com.pricecompare.pricecompare_backend.dto.response.AssistantChatResponse;
import com.pricecompare.pricecompare_backend.service.GeminiLlmService;

import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/assistant")
@CrossOrigin(origins = "http://localhost:5173")
public class AssistantController {

    private final GeminiLlmService geminiLlmService;

    public AssistantController(GeminiLlmService geminiLlmService) {
        this.geminiLlmService = geminiLlmService;
    }

    @PostMapping("/chat")
    public ResponseEntity<AssistantChatResponse> chat(@Valid @RequestBody AssistantChatRequest request) {
        return ResponseEntity.ok(geminiLlmService.chatRefineSearch(request));
    }

    @PostMapping("/analyze-query")
    public ResponseEntity<GeminiLlmService.QueryRequirementAnalysis> analyzeQuery(@RequestBody Map<String, String> body) {
        String query = body != null ? body.getOrDefault("query", "") : "";
        return ResponseEntity.ok(geminiLlmService.analyzeSearchRequirements(query));
    }

    @PostMapping("/compare")
    public ResponseEntity<GeminiLlmService.OfferComparisonResponse> compareOffers(
            @RequestBody GeminiLlmService.OfferComparisonRequest request
    ) {
        return ResponseEntity.ok(geminiLlmService.compareOffersWithLlm(request));
    }
}
