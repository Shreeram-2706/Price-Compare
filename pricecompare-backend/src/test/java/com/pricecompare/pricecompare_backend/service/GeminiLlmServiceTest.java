package com.pricecompare.pricecompare_backend.service;

import com.pricecompare.pricecompare_backend.config.GeminiProperties;
import com.pricecompare.pricecompare_backend.dto.request.AssistantChatRequest;
import com.pricecompare.pricecompare_backend.dto.response.AssistantChatResponse;
import com.pricecompare.pricecompare_backend.enums.OfferAvailability;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderProduct;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderSearchResult;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GeminiLlmServiceTest {

    @Test
    void geminiUnderstandsBudgetQueryAndExtractsCategorySpecs() {
        ExchangeFunction exchange = request -> {
            String path = request.url().getPath();
            if (path.contains(":generateContent")) {
                return Mono.just(ClientResponse.create(HttpStatus.OK)
                        .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                        .body("""
                                {
                                  "candidates": [{
                                    "content": {
                                      "parts": [{
                                        "text": "{\\"searchQuery\\": \\"Mobile Phones\\", \\"category\\": \\"Smartphones\\", \\"minPrice\\": null, \\"maxPrice\\": 20000, \\"targetSpecKeys\\": [\\"Brand\\", \\"RAM\\", \\"Storage\\", \\"Camera\\", \\"Battery\\"]}"
                                      }]
                                    }
                                  }]
                                }
                                """)
                        .build());
            }
            return Mono.just(ClientResponse.create(HttpStatus.NOT_FOUND).build());
        };

        GeminiProperties props = new GeminiProperties();
        props.setEnabled(true);
        props.setApiKey("test-gemini-key");

        GeminiLlmService service = new GeminiLlmService(
                WebClient.builder().exchangeFunction(exchange).build(),
                props,
                new ObjectMapper()
        );

        GeminiLlmService.QueryUnderstanding understanding = service.understandQuery("Mobile Phones Under 20000");

        assertEquals("Mobile Phones", understanding.searchQuery());
        assertEquals("Smartphones", understanding.category());
        assertEquals(new BigDecimal("20000"), understanding.maxPrice());
        assertTrue(understanding.targetSpecKeys().contains("Camera"));
    }

    @Test
    void geminiExtractsA4PaperSpecsIntoOffers() {
        ExchangeFunction exchange = request -> Mono.just(ClientResponse.create(HttpStatus.OK)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .body("""
                        {
                          "candidates": [{
                            "content": {
                              "parts": [{
                                "text": "{\\"items\\": [{\\"index\\": 0, \\"specs\\": {\\"Brand\\": \\"JK Copier\\", \\"GSM\\": \\"75 GSM\\", \\"Colour\\": \\"Bright White\\", \\"Quantity\\": \\"500 Sheets\\"}}]}"
                              }]
                            }
                          }]
                        }
                        """)
                .build());

        GeminiProperties props = new GeminiProperties();
        props.setEnabled(true);
        props.setApiKey("test-gemini-key");

        GeminiLlmService service = new GeminiLlmService(
                WebClient.builder().exchangeFunction(exchange).build(),
                props,
                new ObjectMapper()
        );

        ProviderSearchResult input = new ProviderSearchResult(
                "DISCOVERY",
                "A4 Size Paper",
                List.of(new ProviderProduct(
                        "JK Copier A4 Paper 75 GSM 500 Sheets Bright White",
                        "IndiaMART",
                        "indiamart.com",
                        null,
                        new BigDecimal("295"),
                        null,
                        "INR",
                        "https://www.indiamart.com/proddetail/jk-copier-123.html",
                        null,
                        null,
                        "DISCOVERY",
                        OfferAvailability.IN_STOCK
                )),
                Instant.now(),
                true,
                null
        );

        GeminiLlmService.QueryUnderstanding understanding = new GeminiLlmService.QueryUnderstanding(
                "A4 Size Paper",
                "Paper & Stationery",
                null,
                null,
                List.of("Brand", "GSM", "Colour", "Quantity")
        );

        List<ProviderSearchResult> enriched = service.enrichSpecifications(List.of(input), understanding);
        ProviderProduct item = enriched.get(0).products().get(0);

        assertEquals("JK Copier", item.specifications().get("Brand"));
        assertEquals("75 GSM", item.specifications().get("GSM"));
        assertEquals("Bright White", item.specifications().get("Colour"));
        assertEquals("500 Sheets", item.specifications().get("Quantity"));
    }

    @Test
    void deterministicFallbackHandlesBudgetAndA4PaperWithoutApiKey() {
        GeminiProperties props = new GeminiProperties();
        props.setEnabled(true);
        props.setApiKey("");

        GeminiLlmService service = new GeminiLlmService(
                WebClient.builder().build(),
                props,
                new ObjectMapper()
        );

        GeminiLlmService.QueryUnderstanding phoneUnderstanding = service.understandQuery("Mobiles Phones Under 20000");
        assertEquals("Mobiles Phones", phoneUnderstanding.searchQuery());
        assertEquals(new BigDecimal("20000"), phoneUnderstanding.maxPrice());
        assertTrue(phoneUnderstanding.targetSpecKeys().contains("Camera"));

        ProviderSearchResult paperInput = new ProviderSearchResult(
                "DISCOVERY",
                "A4 Paper",
                List.of(new ProviderProduct(
                        "Orient Platinum A4 Copier Paper 70 GSM 500 Sheets Bright White",
                        "IndiaMART",
                        "indiamart.com",
                        null,
                        new BigDecimal("300"),
                        null,
                        "INR",
                        "https://www.indiamart.com/proddetail/orient-123.html",
                        null,
                        null,
                        "DISCOVERY",
                        OfferAvailability.IN_STOCK
                )),
                Instant.now(),
                true,
                null
        );

        GeminiLlmService.QueryUnderstanding paperUnderstanding = service.understandQuery("A4 Size Paper");
        ProviderProduct paperItem = service.enrichSpecifications(List.of(paperInput), paperUnderstanding)
                .get(0).products().get(0);

        assertEquals("70 GSM", paperItem.specifications().get("GSM"));
        assertEquals("500 Sheets", paperItem.specifications().get("Quantity"));
        assertEquals("Bright White", paperItem.specifications().get("Colour"));
        assertEquals("A4", paperItem.specifications().get("Size"));
    }

    @Test
    void assistantChatAsksForPaperSpecsThenProducesRefinedQuery() {
        GeminiProperties props = new GeminiProperties();
        props.setEnabled(true);
        props.setApiKey("");

        GeminiLlmService service = new GeminiLlmService(
                WebClient.builder().build(),
                props,
                new ObjectMapper()
        );

        AssistantChatResponse initial = service.chatRefineSearch(new AssistantChatRequest(
                "A4 Size Paper",
                List.of(),
                "Help me specify requirements for A4 Size Paper",
                "Paper & Stationery",
                List.of("Brand", "GSM", "Colour", "Quantity")
        ));
        assertTrue(!initial.readyToSearch());
        assertTrue(initial.reply().contains("GSM"));

        AssistantChatResponse partial = service.chatRefineSearch(new AssistantChatRequest(
                "A4 Size Paper",
                List.of(new AssistantChatRequest.ChatMessage("assistant", initial.reply())),
                "75 GSM Bright White 500 Sheets JK Copier",
                "Paper & Stationery",
                List.of("Brand", "GSM", "Colour", "Quantity")
        ));
        assertTrue(!partial.readyToSearch());
        assertTrue(partial.reply().contains("Delivery Location"));

        AssistantChatResponse complete = service.chatRefineSearch(new AssistantChatRequest(
                "A4 Size Paper",
                List.of(
                        new AssistantChatRequest.ChatMessage("assistant", initial.reply()),
                        new AssistantChatRequest.ChatMessage("user", "75 GSM Bright White 500 Sheets JK Copier"),
                        new AssistantChatRequest.ChatMessage("assistant", partial.reply())
                ),
                "Delivery: Coimbatore, Within 3 days",
                "Paper & Stationery",
                List.of("Brand", "GSM", "Colour", "Quantity")
        ));
        assertTrue(complete.readyToSearch());
        assertTrue(complete.refinedQuery().contains("75 GSM"));
        assertEquals("75 GSM", complete.collectedSpecs().get("GSM"));
        assertEquals("Coimbatore", complete.deliveryLocation());
    }

    @Test
    void analyzeSearchRequirementsReadsSearchBarAndAsksOnlyMissingDetails() {
        GeminiProperties props = new GeminiProperties();
        props.setEnabled(true);
        props.setApiKey("");

        GeminiLlmService service = new GeminiLlmService(
                WebClient.builder().build(),
                props,
                new ObjectMapper()
        );

        GeminiLlmService.QueryRequirementAnalysis analysis =
                service.analyzeSearchRequirements("75 GSM A4 Size Paper");

        assertTrue(analysis.needsClarification());
        assertEquals("75 GSM", analysis.detectedSpecs().get("GSM"));
        assertTrue(analysis.missingFields().stream().noneMatch(f -> f.equalsIgnoreCase("GSM")));
        assertTrue(analysis.missingFields().stream().anyMatch(f -> f.equalsIgnoreCase("Brand")));
        assertTrue(analysis.missingFields().stream().anyMatch(f -> f.equalsIgnoreCase("Budget")));
        assertTrue(analysis.missingFields().stream().noneMatch(f -> f.equalsIgnoreCase("Expected Delivery Date")));
    }

    @Test
    void analyzeSearchRequirementsRecognizesIphoneAsAppleAndSkipsFixedPhoneSpecs() {
        GeminiProperties props = new GeminiProperties();
        props.setEnabled(true);
        props.setApiKey("");

        GeminiLlmService service = new GeminiLlmService(
                WebClient.builder().build(),
                props,
                new ObjectMapper()
        );

        GeminiLlmService.QueryRequirementAnalysis analysis =
                service.analyzeSearchRequirements("Iphone 17 Pro Max");

        assertEquals("Apple", analysis.detectedSpecs().get("Brand"));
        assertTrue(analysis.missingFields().stream().noneMatch(f -> f.equalsIgnoreCase("Brand")));
        assertTrue(analysis.missingFields().stream().noneMatch(f -> f.equalsIgnoreCase("Processor")));
        assertTrue(analysis.missingFields().contains("Storage"));
        assertTrue(analysis.missingFields().contains("Colour"));
    }
}
