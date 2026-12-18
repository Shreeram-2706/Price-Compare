package com.pricecompare.pricecompare_backend.service;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import com.pricecompare.pricecompare_backend.config.GeminiProperties;
import com.pricecompare.pricecompare_backend.dto.request.AssistantChatRequest;
import com.pricecompare.pricecompare_backend.dto.request.SearchRequest;
import com.pricecompare.pricecompare_backend.dto.response.AssistantChatResponse;
import com.pricecompare.pricecompare_backend.dto.response.ProductOfferResponse;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderProduct;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderSearchResult;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class GeminiLlmService {

    private static final Logger log = LoggerFactory.getLogger(GeminiLlmService.class);
    private static final int MAX_CACHE_ENTRIES = 200;
    private static final int MAX_LLM_SPEC_ITEMS = 25;

    private static final Pattern UNDER_PRICE_PATTERN = Pattern.compile(
            "(?i)\\b(?:under|below|less\\s+than|upto|up\\s+to|within|max(?:imum)?|budget)\\s*(?:rs\\.?|inr|₹)?\\s*([0-9][0-9,]*(?:\\.[0-9]+)?)\\s*(k|lakh|lac)?\\b"
    );
    private static final Pattern ABOVE_PRICE_PATTERN = Pattern.compile(
            "(?i)\\b(?:above|over|more\\s+than|min(?:imum)?|starting\\s+from|from)\\s*(?:rs\\.?|inr|₹)?\\s*([0-9][0-9,]*(?:\\.[0-9]+)?)\\s*(k|lakh|lac)?\\b"
    );
    private static final Pattern BETWEEN_PRICE_PATTERN = Pattern.compile(
            "(?i)\\bbetween\\s*(?:rs\\.?|inr|₹)?\\s*([0-9][0-9,]*(?:\\.[0-9]+)?)\\s*(k|lakh|lac)?\\s*(?:and|to|-)\\s*(?:rs\\.?|inr|₹)?\\s*([0-9][0-9,]*(?:\\.[0-9]+)?)\\s*(k|lakh|lac)?\\b"
    );
    private static final Pattern GSM_PATTERN = Pattern.compile("\\b(\\d{2,3})\\s*gsm\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern SHEETS_PATTERN = Pattern.compile("\\b(\\d{2,5})\\s*(?:sheets?|ream|reams|pages)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern CAMERA_PATTERN = Pattern.compile("\\b(\\d{2,3}\\s*MP(?:\\s*\\+\\s*\\d{1,3}\\s*MP)?)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern COLOUR_PATTERN = Pattern.compile("\\b(bright\\s+white|natural\\s+white|off\\s+white|desert\\s+titanium|natural\\s+titanium|white|black|blue|green|red|silver|gold|titanium|grey|gray|purple|pink|yellow|orange|ivory|brown|copper)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern RAM_SPEC_PATTERN = Pattern.compile("\\b(\\d{1,3}\\s*GB)\\s*(?:DDR\\d[A-Z]*\\s*)?RAM\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern STORAGE_SPEC_PATTERN = Pattern.compile("\\b(\\d{1,4}\\s*(?:GB|TB))\\s*(?:NVMe\\s*|PCIe\\s*)?(?:SSD|HDD|ROM|Storage|Internal)\\b", Pattern.CASE_INSENSITIVE);

    public record QueryUnderstanding(
            String searchQuery,
            String category,
            BigDecimal minPrice,
            BigDecimal maxPrice,
            List<String> targetSpecKeys
    ) {}

    public record QueryRequirementAnalysis(
            boolean needsClarification,
            String reply,
            String category,
            Map<String, String> detectedSpecs,
            List<String> missingFields,
            List<String> targetSpecKeys,
            List<String> suggestedReplies
    ) {}

    private final WebClient webClient;
    private final GeminiProperties properties;
    private final ObjectMapper objectMapper;
    private final java.util.Set<String> unavailableModels = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private volatile String resolvedModel;
    private final Map<String, QueryUnderstanding> understandingCache = Collections.synchronizedMap(
            new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, QueryUnderstanding> eldest) {
                    return size() > MAX_CACHE_ENTRIES;
                }
            }
    );

    public GeminiLlmService(
            @Qualifier("geminiWebClient") WebClient webClient,
            GeminiProperties properties,
            ObjectMapper objectMapper
    ) {
        this.webClient = webClient;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    public boolean isConfigured() {
        return properties.isEnabled()
                && properties.getApiKey() != null
                && !properties.getApiKey().isBlank();
    }

    public QueryUnderstanding understandQuery(String rawQuery) {
        if (rawQuery == null || rawQuery.isBlank()) {
            return new QueryUnderstanding("", null, null, null, List.of());
        }

        String cacheKey = rawQuery.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        QueryUnderstanding cached = understandingCache.get(cacheKey);
        if (cached != null) {
            return cached;
        }

        QueryUnderstanding fallback = parseQueryDeterministically(rawQuery);
        QueryUnderstanding resolved = fallback;

        if (isConfigured()) {
            try {
                QueryUnderstanding llmResult = callGeminiForQueryUnderstanding(rawQuery, fallback);
                if (llmResult != null && hasText(llmResult.searchQuery())) {
                    resolved = llmResult;
                }
            } catch (Exception ex) {
                log.warn("Gemini query understanding failed for '{}', using deterministic fallback: {}", rawQuery, ex.getMessage());
            }
        }

        understandingCache.put(cacheKey, resolved);
        return resolved;
    }

    public List<ProviderSearchResult> enrichSpecifications(
            List<ProviderSearchResult> results,
            QueryUnderstanding understanding
    ) {
        if (results == null || results.isEmpty()) {
            return results;
        }

        List<String> targetKeys = understanding != null && understanding.targetSpecKeys() != null
                ? understanding.targetSpecKeys()
                : List.of();
        String category = understanding != null ? understanding.category() : null;

        List<ProviderSearchResult> baselineResults = applyDeterministicSpecs(results, category);

        if (!isConfigured() || targetKeys.isEmpty()) {
            return baselineResults;
        }

        try {
            return applyGeminiSpecs(baselineResults, category, targetKeys);
        } catch (Exception ex) {
            log.warn("Gemini specification extraction failed, keeping deterministic/scraped specs: {}", ex.getMessage());
            return baselineResults;
        }
    }

    private QueryUnderstanding callGeminiForQueryUnderstanding(String rawQuery, QueryUnderstanding fallback) {
        String prompt = """
                You are a helpful Indian product search assistant.
                Analyze the user's product search query and return ONLY a JSON object with:
                - "searchQuery": the core product query suitable for shopping search engines (remove price constraints like "under 20000" or "below 500", keep brand/model/product words).
                - "category": short product category name (e.g. "Smartphones", "A4 Paper & Stationery", "Laptops").
                - "minPrice": number in INR if the user specified a minimum price/budget, else null.
                - "maxPrice": number in INR if the user specified a maximum price/budget (e.g. "under 20000" -> 20000, "below 20k" -> 20000), else null.
                - "targetSpecKeys": array of 5 to 8 practical, buyer-friendly specification attribute names most important for choosing and comparing products in this category. Always include "Purpose" (for use-case like Office, Gaming, Regular Use) and "Colour" where relevant:
                  * Laptops: ["Brand", "Purpose", "Operating System", "Processor", "RAM", "Storage", "Graphics Card", "Display Size", "Colour"]
                  * Smartphones: ["Brand", "Purpose", "RAM", "Storage", "Camera", "Battery", "Colour"]
                  * A4 Paper: ["Brand", "Purpose", "GSM", "Colour", "Pack Size", "Size"]
                  * Other products: include Brand, Purpose (if relevant), key size/capacity/material/technical specs, and Colour.

                User query: %s
                """.formatted(rawQuery);

        JsonNode parsed = invokeGeminiJson(prompt);
        if (parsed == null || !parsed.isObject()) {
            return null;
        }

        String searchQuery = getText(parsed, "searchQuery");
        if (!hasText(searchQuery)) {
            searchQuery = fallback.searchQuery();
        }
        String category = firstNonBlank(getText(parsed, "category"), fallback.category());
        BigDecimal minPrice = parsed.has("minPrice") && !parsed.get("minPrice").isNull()
                ? parsePositiveDecimal(parsed.get("minPrice"))
                : fallback.minPrice();
        BigDecimal maxPrice = parsed.has("maxPrice") && !parsed.get("maxPrice").isNull()
                ? parsePositiveDecimal(parsed.get("maxPrice"))
                : fallback.maxPrice();

        List<String> specKeys = new ArrayList<>();
        JsonNode keysNode = parsed.path("targetSpecKeys");
        if (keysNode.isArray()) {
            for (JsonNode keyNode : keysNode) {
                String k = keyNode.asText("").trim();
                if (!k.isEmpty() && specKeys.size() < 8) {
                    specKeys.add(k);
                }
            }
        }
        if (specKeys.isEmpty()) {
            specKeys = fallback.targetSpecKeys();
        }

        return new QueryUnderstanding(searchQuery.trim(), category, minPrice, maxPrice, List.copyOf(specKeys));
    }

    private List<ProviderSearchResult> applyGeminiSpecs(
            List<ProviderSearchResult> results,
            String category,
            List<String> targetKeys
    ) {
        record ItemRef(int resultIdx, int productIdx, ProviderProduct product) {}

        List<ItemRef> candidates = new ArrayList<>();
        for (int r = 0; r < results.size(); r++) {
            ProviderSearchResult res = results.get(r);
            if (res == null || !res.successful() || res.products() == null) {
                continue;
            }
            for (int p = 0; p < res.products().size(); p++) {
                ProviderProduct product = res.products().get(p);
                if (product == null || !hasText(product.productTitle())) {
                    continue;
                }
                if (candidates.size() < MAX_LLM_SPEC_ITEMS) {
                    candidates.add(new ItemRef(r, p, product));
                }
            }
        }

        if (candidates.isEmpty()) {
            return results;
        }

        StringBuilder itemsText = new StringBuilder();
        for (int i = 0; i < candidates.size(); i++) {
            ProviderProduct p = candidates.get(i).product();
            itemsText.append(i)
                    .append(". Title: ").append(p.productTitle());
            if (hasText(p.description())) {
                String desc = p.description().length() > 220
                        ? p.description().substring(0, 220)
                        : p.description();
                itemsText.append(" | Details: ").append(desc);
            }
            itemsText.append("\n");
        }

        String prompt = """
                Extract structured product specifications for each item below.
                Category: %s
                Target specification keys: %s

                Rules:
                - Return ONLY a JSON object: {"items": [{"index": 0, "specs": {"Key": "Value"}}]}
                - Only include keys where a value is clearly stated or unambiguously known from the title/details (do NOT guess or invent numbers).
                - Keep values concise (e.g. "75 GSM", "500 Sheets", "Bright White", "128 GB", "50 MP").

                Items:
                %s
                """.formatted(
                category != null ? category : "General",
                String.join(", ", targetKeys),
                itemsText
        );

        JsonNode parsed = invokeGeminiJson(prompt);
        if (parsed == null || !parsed.path("items").isArray()) {
            return results;
        }

        Map<Integer, Map<String, String>> extractedByCandidateIdx = new LinkedHashMap<>();
        for (JsonNode itemNode : parsed.path("items")) {
            int idx = itemNode.path("index").asInt(-1);
            JsonNode specsNode = itemNode.path("specs");
            if (idx < 0 || idx >= candidates.size() || !specsNode.isObject()) {
                continue;
            }
            Map<String, String> specMap = new LinkedHashMap<>();
            specsNode.properties().forEach(entry -> {
                String k = entry.getKey() == null ? "" : entry.getKey().trim();
                String v = entry.getValue() == null || entry.getValue().isNull()
                        ? ""
                        : entry.getValue().asText("").trim();
                if (!k.isEmpty() && !v.isEmpty() && !v.equalsIgnoreCase("null") && !v.equalsIgnoreCase("unknown") && !v.equalsIgnoreCase("n/a")) {
                    specMap.put(k, v);
                }
            });
            if (!specMap.isEmpty()) {
                extractedByCandidateIdx.put(idx, specMap);
            }
        }

        if (extractedByCandidateIdx.isEmpty()) {
            return results;
        }

        List<List<ProviderProduct>> mutableLists = new ArrayList<>(results.size());
        for (ProviderSearchResult res : results) {
            mutableLists.add(res != null && res.products() != null ? new ArrayList<>(res.products()) : null);
        }

        for (Map.Entry<Integer, Map<String, String>> entry : extractedByCandidateIdx.entrySet()) {
            ItemRef ref = candidates.get(entry.getKey());
            ProviderProduct original = ref.product();
            Map<String, String> merged = new LinkedHashMap<>();
            if (original.specifications() != null) {
                merged.putAll(original.specifications());
            }
            entry.getValue().forEach(merged::putIfAbsent);

            mutableLists.get(ref.resultIdx()).set(ref.productIdx(), copyWithSpecs(original, merged));
        }

        List<ProviderSearchResult> updated = new ArrayList<>(results.size());
        for (int i = 0; i < results.size(); i++) {
            ProviderSearchResult res = results.get(i);
            if (res == null || mutableLists.get(i) == null) {
                updated.add(res);
            } else {
                updated.add(new ProviderSearchResult(
                        res.providerName(),
                        res.searchQuery(),
                        List.copyOf(mutableLists.get(i)),
                        res.retrievedAt(),
                        res.successful(),
                        res.errorMessage()
                ));
            }
        }
        return updated;
    }

    private JsonNode invokeGeminiJson(String prompt) {
        Map<String, Object> body = Map.of(
                "contents", List.of(Map.of(
                        "parts", List.of(Map.of("text", prompt))
                )),
                "generationConfig", Map.of(
                        "temperature", 0.1,
                        "responseMimeType", "application/json"
                )
        );

        Duration timeout = Duration.ofSeconds(Math.max(5, properties.getTimeoutSeconds()));
        JsonNode response = invokeWithModelFallback(body, timeout);

        if (response == null) {
            return null;
        }
        String rawText = response.path("candidates")
                .path(0)
                .path("content")
                .path("parts")
                .path(0)
                .path("text")
                .asText(null);
        if (!hasText(rawText)) {
            return null;
        }
        String cleanedJson = stripMarkdownCodeFences(rawText);
        return objectMapper.readTree(cleanedJson);
    }

    private JsonNode invokeWithModelFallback(Map<String, Object> body, Duration timeout) {
        List<String> candidates = new ArrayList<>();
        if (hasText(resolvedModel) && !unavailableModels.contains(resolvedModel)) {
            candidates.add(resolvedModel);
        }
        if (hasText(properties.getModel()) && !unavailableModels.contains(properties.getModel()) && !candidates.contains(properties.getModel())) {
            candidates.add(properties.getModel());
        }
        for (String fallbackModel : List.of("gemini-flash-latest", "gemini-2.5-flash-lite", "gemini-2.5-flash", "gemini-2.0-flash", "gemini-2.0-flash-lite", "gemini-pro-latest")) {
            if (!unavailableModels.contains(fallbackModel) && !candidates.contains(fallbackModel)) {
                candidates.add(fallbackModel);
            }
        }

        Exception lastError = null;
        for (String model : candidates) {
            try {
                JsonNode res = postGeminiGenerateContent(model, body, timeout);
                resolvedModel = model;
                return res;
            } catch (org.springframework.web.reactive.function.client.WebClientResponseException.NotFound nf) {
                log.warn("Gemini model '{}' returned 404 Not Found; caching as unavailable and trying next.", model);
                unavailableModels.add(model);
                lastError = nf;
            } catch (org.springframework.web.reactive.function.client.WebClientResponseException ex) {
                log.warn("Gemini model '{}' failed ({}); trying next model.", model, ex.getStatusCode().value());
                lastError = ex;
            } catch (Exception ex) {
                if (ex.getCause() instanceof java.util.concurrent.TimeoutException || ex.getMessage() != null && ex.getMessage().contains("TimeoutException")) {
                    log.warn("Gemini model '{}' timed out; trying next model.", model);
                    lastError = ex;
                } else {
                    throw ex;
                }
            }
        }

        List<String> discoveredModels = discoverAvailableGenerateContentModels(timeout);
        for (String discovered : discoveredModels) {
            if (candidates.contains(discovered) || unavailableModels.contains(discovered)) {
                continue;
            }
            try {
                log.info("Trying auto-discovered Gemini text model: {}", discovered);
                JsonNode res = postGeminiGenerateContent(discovered, body, timeout);
                resolvedModel = discovered;
                return res;
            } catch (org.springframework.web.reactive.function.client.WebClientResponseException.NotFound nf) {
                unavailableModels.add(discovered);
                lastError = nf;
            } catch (Exception ex) {
                log.warn("Auto-discovered Gemini model '{}' failed ({}); trying next.", discovered, ex.getMessage());
                lastError = ex;
            }
        }

        if (lastError instanceof RuntimeException runtimeEx) {
            throw runtimeEx;
        }
        if (lastError != null) {
            throw new IllegalStateException("All Gemini models failed", lastError);
        }
        return null;
    }

    private List<String> discoverAvailableGenerateContentModels(Duration timeout) {
        try {
            JsonNode modelsResponse = webClient.get()
                    .uri("/v1beta/models")
                    .header("x-goog-api-key", properties.getApiKey())
                    .retrieve()
                    .bodyToMono(JsonNode.class)
                    .timeout(timeout)
                    .block();
            if (modelsResponse == null || !modelsResponse.path("models").isArray()) {
                return List.of();
            }
            List<String> flashModels = new ArrayList<>();
            List<String> otherModels = new ArrayList<>();
            for (JsonNode modelNode : modelsResponse.path("models")) {
                String name = modelNode.path("name").asText("");
                if (name.startsWith("models/")) {
                    name = name.substring("models/".length());
                }
                String lowerName = name.toLowerCase(Locale.ROOT);
                if (name.isBlank()
                        || lowerName.contains("tts")
                        || lowerName.contains("image")
                        || lowerName.contains("audio")
                        || lowerName.contains("embedding")
                        || lowerName.contains("aqa")
                        || lowerName.contains("robotics")
                        || lowerName.contains("computer-use")
                        || lowerName.contains("veo")
                        || lowerName.contains("imagen")) {
                    continue;
                }
                boolean supportsGenerate = false;
                for (JsonNode method : modelNode.path("supportedGenerationMethods")) {
                    if ("generateContent".equals(method.asText(""))) {
                        supportsGenerate = true;
                        break;
                    }
                }
                if (!supportsGenerate) {
                    continue;
                }
                if (lowerName.contains("flash")) {
                    flashModels.add(name);
                } else {
                    otherModels.add(name);
                }
            }
            List<String> ordered = new ArrayList<>(flashModels);
            ordered.addAll(otherModels);
            return ordered;
        } catch (Exception ex) {
            log.warn("Failed to list available Gemini models: {}", ex.getMessage());
            return List.of();
        }
    }

    private JsonNode postGeminiGenerateContent(String model, Map<String, Object> body, Duration timeout) {
        return webClient.post()
                .uri("/v1beta/models/{model}:generateContent", model)
                .header("x-goog-api-key", properties.getApiKey())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .retrieve()
                .bodyToMono(JsonNode.class)
                .timeout(timeout)
                .block();
    }

    private List<ProviderSearchResult> applyDeterministicSpecs(List<ProviderSearchResult> results, String category) {
        List<ProviderSearchResult> updated = new ArrayList<>(results.size());
        for (ProviderSearchResult result : results) {
            if (result == null || !result.successful() || result.products() == null) {
                updated.add(result);
                continue;
            }
            List<ProviderProduct> products = new ArrayList<>(result.products().size());
            for (ProviderProduct product : result.products()) {
                if (product == null) {
                    continue;
                }
                Map<String, String> merged = new LinkedHashMap<>();
                if (product.specifications() != null) {
                    merged.putAll(product.specifications());
                }
                extractDeterministicCategorySpecs(product.productTitle(), product.description(), category, merged);
                products.add(merged.equals(product.specifications() == null ? Map.of() : product.specifications())
                        ? product
                        : copyWithSpecs(product, merged));
            }
            updated.add(new ProviderSearchResult(
                    result.providerName(),
                    result.searchQuery(),
                    products,
                    result.retrievedAt(),
                    result.successful(),
                    result.errorMessage()
            ));
        }
        return updated;
    }

    private void extractDeterministicCategorySpecs(
            String title,
            String description,
            String category,
            Map<String, String> specs
    ) {
        String combined = (hasText(title) ? title : "") + " " + (hasText(description) ? description : "");
        if (combined.isBlank()) {
            return;
        }

        Matcher gsm = GSM_PATTERN.matcher(combined);
        if (gsm.find()) {
            specs.putIfAbsent("GSM", gsm.group(1) + " GSM");
        }

        Matcher sheets = SHEETS_PATTERN.matcher(combined);
        if (sheets.find()) {
            specs.putIfAbsent("Quantity", sheets.group(0).trim());
        }

        Matcher camera = CAMERA_PATTERN.matcher(combined);
        if (camera.find()) {
            specs.putIfAbsent("Camera", camera.group(1).replaceAll("\\s+", " ").toUpperCase(Locale.ROOT));
        }

        Matcher ram = RAM_SPEC_PATTERN.matcher(combined);
        if (ram.find()) {
            specs.putIfAbsent("RAM", ram.group(1).toUpperCase(Locale.ROOT).replaceAll("\\s+", " "));
        }

        Matcher storage = STORAGE_SPEC_PATTERN.matcher(combined);
        if (storage.find()) {
            specs.putIfAbsent("Storage", storage.group(1).toUpperCase(Locale.ROOT).replaceAll("\\s+", " "));
        }

        Matcher colour = COLOUR_PATTERN.matcher(combined);
        if (colour.find()) {
            specs.putIfAbsent("Colour", capitalizeWords(colour.group(1)));
        }

        if (category != null && (category.toLowerCase(Locale.ROOT).contains("paper") || combined.toLowerCase(Locale.ROOT).contains("a4"))) {
            if (combined.toLowerCase(Locale.ROOT).contains("a4")) {
                specs.putIfAbsent("Size", "A4");
            }
        }

        String detectedBrand = detectImplicitOrExplicitBrand(combined);
        if (detectedBrand != null) {
            specs.putIfAbsent("Brand", detectedBrand);
        }

        String lowerCombined = combined.toLowerCase(Locale.ROOT);
        Matcher osMatcher = Pattern.compile("(?i)\\b(windows\\s*1[01]|win\\s*1[01]|macos|mac\\s*os|ubuntu|linux|dos|chrome\\s*os)\\b").matcher(combined);
        if (osMatcher.find()) {
            String os = osMatcher.group(1).replaceAll("(?i)^win\\s*", "Windows ").replaceAll("\\s+", " ").trim();
            specs.putIfAbsent("Operating System", capitalizeWords(os));
        }

        Matcher gpuMatcher = Pattern.compile("(?i)\\b((?:nvidia\\s+)?(?:geforce\\s+)?(?:rtx|gtx)\\s*\\d{3,4}(?:\\s*ti)?|radeon\\s*(?:rx\\s*\\d{3,4}|graphics)|iris\\s*xe|integrated\\s*graphics|dedicated\\s*graphics)\\b").matcher(combined);
        if (gpuMatcher.find()) {
            specs.putIfAbsent("Graphics Card", gpuMatcher.group(1).trim());
        }

        if (lowerCombined.contains("gaming")) {
            specs.putIfAbsent("Purpose", "Gaming");
        } else if (lowerCombined.contains("office") || lowerCombined.contains("business") || lowerCombined.contains("work")) {
            specs.putIfAbsent("Purpose", "Office / Work");
        } else if (lowerCombined.contains("regular use") || lowerCombined.contains("everyday") || lowerCombined.contains("daily use") || lowerCombined.contains("student")) {
            specs.putIfAbsent("Purpose", "Regular Use");
        }
    }

    private String detectImplicitOrExplicitBrand(String text) {
        if (!hasText(text)) return null;
        String lower = text.toLowerCase(Locale.ROOT);
        if (lower.matches(".*\\b(apple|iphone|ipad|macbook|airpods)\\b.*")) return "Apple";
        if (lower.matches(".*\\b(samsung|galaxy)\\b.*")) return "Samsung";
        if (lower.matches(".*\\b(google\\s+pixel|pixel\\s+\\d)\\b.*")) return "Google";
        if (lower.matches(".*\\b(xiaomi|redmi|poco|mi\\s+\\d)\\b.*")) return "Xiaomi";
        if (lower.matches(".*\\b(oneplus)\\b.*")) return "OnePlus";
        if (lower.matches(".*\\b(vivo)\\b.*")) return "Vivo";
        if (lower.matches(".*\\b(oppo)\\b.*")) return "OPPO";
        if (lower.matches(".*\\b(realme)\\b.*")) return "Realme";
        if (lower.matches(".*\\b(motorola|moto\\s+[a-z]\\d+)\\b.*")) return "Motorola";
        if (lower.matches(".*\\b(dell|inspiron|xps|latitude)\\b.*")) return "Dell";
        if (lower.matches(".*\\b(hp|pavilion|victus|elitebook|envy)\\b.*")) return "HP";
        if (lower.matches(".*\\b(lenovo|thinkpad|ideapad|legion)\\b.*")) return "Lenovo";
        if (lower.matches(".*\\b(asus|rog|zenbook|vivobook)\\b.*")) return "ASUS";
        if (lower.matches(".*\\b(acer|nitro|aspire|predator)\\b.*")) return "Acer";
        if (lower.matches(".*\\b(milton)\\b.*")) return "Milton";
        if (lower.matches(".*\\b(jk\\s*copier)\\b.*")) return "JK Copier";
        if (lower.matches(".*\\b(jk\\s*easy|jk\\s*paper)\\b.*")) return "JK Paper";
        return null;
    }

    QueryUnderstanding parseQueryDeterministically(String rawQuery) {
        String working = rawQuery == null ? "" : rawQuery.trim();
        BigDecimal minPrice = null;
        BigDecimal maxPrice = null;

        Matcher betweenMatcher = BETWEEN_PRICE_PATTERN.matcher(working);
        if (betweenMatcher.find()) {
            minPrice = parsePriceToken(betweenMatcher.group(1), betweenMatcher.group(2));
            maxPrice = parsePriceToken(betweenMatcher.group(3), betweenMatcher.group(4));
            working = betweenMatcher.replaceAll(" ");
        } else {
            Matcher underMatcher = UNDER_PRICE_PATTERN.matcher(working);
            if (underMatcher.find()) {
                maxPrice = parsePriceToken(underMatcher.group(1), underMatcher.group(2));
                working = underMatcher.replaceAll(" ");
            }
            Matcher aboveMatcher = ABOVE_PRICE_PATTERN.matcher(working);
            if (aboveMatcher.find()) {
                minPrice = parsePriceToken(aboveMatcher.group(1), aboveMatcher.group(2));
                working = aboveMatcher.replaceAll(" ");
            }
        }

        String cleanedQuery = working.replaceAll("\\s+", " ").trim();
        if (cleanedQuery.isEmpty()) {
            cleanedQuery = rawQuery == null ? "" : rawQuery.trim();
        }

        String lower = cleanedQuery.toLowerCase(Locale.ROOT);
        String category = null;
        List<String> targetSpecKeys = List.of();

        if (lower.contains("a4") || lower.contains("paper") || lower.contains("copier")) {
            category = "Paper & Stationery";
            targetSpecKeys = List.of("Brand", "GSM", "Colour", "Pack Size", "Size");
        } else if (lower.contains("phone") || lower.contains("mobile") || lower.contains("smartphone") || lower.contains("iphone") || lower.contains("galaxy") || lower.contains("pixel")) {
            category = "Smartphones";
            boolean isSpecificModel = lower.matches(".*\\b(iphone\\s+\\d+|galaxy\\s+[sa]\\d+|pixel\\s+\\d+|oneplus\\s+\\d+|redmi\\s+note\\s+\\d+|vivo\\s+[a-z]\\d+)\\b.*");
            targetSpecKeys = isSpecificModel
                    ? List.of("Brand", "RAM", "Storage", "Colour")
                    : List.of("Brand", "Purpose", "RAM", "Storage", "Camera", "Battery", "Colour");
        } else if (lower.contains("laptop") || lower.contains("notebook")) {
            category = "Laptops";
            targetSpecKeys = List.of("Brand", "Purpose", "Operating System", "Processor", "RAM", "Storage", "Graphics Card", "Display Size", "Colour");
        } else if (lower.contains("bottle") || lower.contains("flask") || lower.contains("thermos")) {
            category = "Bottles & Flasks";
            targetSpecKeys = List.of("Brand", "Capacity", "Material", "Insulation", "Colour");
        }

        return new QueryUnderstanding(cleanedQuery, category, minPrice, maxPrice, targetSpecKeys);
    }

    private BigDecimal parsePriceToken(String numberPart, String unitPart) {
        if (numberPart == null || numberPart.isBlank()) {
            return null;
        }
        try {
            BigDecimal base = new BigDecimal(numberPart.replace(",", "").trim());
            if (unitPart != null) {
                String u = unitPart.trim().toLowerCase(Locale.ROOT);
                if (u.equals("k")) {
                    base = base.multiply(new BigDecimal("1000"));
                } else if (u.equals("lakh") || u.equals("lac")) {
                    base = base.multiply(new BigDecimal("100000"));
                }
            }
            return base.compareTo(BigDecimal.ZERO) > 0 ? base : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private ProviderProduct copyWithSpecs(ProviderProduct p, Map<String, String> specs) {
        return new ProviderProduct(
                p.productTitle(),
                p.merchantName(),
                p.merchantDomain(),
                p.providerProductId(),
                p.price(),
                p.originalPrice(),
                p.currency(),
                p.productUrl(),
                p.imageUrl(),
                p.deliveryInformation(),
                p.providerName(),
                p.availability(),
                p.description(),
                p.stockNote(),
                specs.isEmpty() ? Map.of() : Map.copyOf(specs)
        );
    }

    public QueryRequirementAnalysis analyzeSearchRequirements(String rawQuery) {
        String trimmed = rawQuery == null ? "" : rawQuery.trim();
        if (trimmed.isEmpty()) {
            return new QueryRequirementAnalysis(
                    false,
                    "",
                    null,
                    Map.of(),
                    List.of(),
                    List.of(),
                    List.of()
            );
        }

        QueryUnderstanding understanding = parseQueryDeterministically(trimmed);
        Map<String, String> detected = new LinkedHashMap<>();
        extractDeterministicCategorySpecs(trimmed, null, understanding.category(), detected);
        if (understanding.maxPrice() != null) {
            detected.put("Budget", "Under ₹" + understanding.maxPrice().toPlainString());
        } else if (understanding.minPrice() != null) {
            detected.put("Budget", "Above ₹" + understanding.minPrice().toPlainString());
        }

        if (isConfigured()) {
            try {
                QueryRequirementAnalysis llmAnalysis = callGeminiForRequirementAnalysis(trimmed, understanding, detected);
                if (llmAnalysis != null && hasText(llmAnalysis.reply())) {
                    return llmAnalysis;
                }
            } catch (Exception ex) {
                log.warn("Gemini requirement analysis failed for '{}', using deterministic fallback: {}", trimmed, ex.getMessage());
            }
        }

        return buildDeterministicRequirementAnalysis(trimmed, understanding, detected);
    }

    private QueryRequirementAnalysis callGeminiForRequirementAnalysis(
            String rawQuery,
            QueryUnderstanding understanding,
            Map<String, String> deterministicDetected
    ) {
        String prompt = """
                You are a friendly, knowledgeable product advisor for an Indian shopping comparison platform.
                Read the user's search bar query carefully BEFORE any products are displayed, and help solve their actual buying need — even if they aren't familiar with technical specs.
                1. Identify any specifications or requirements ALREADY mentioned or implied by the query:
                   - Recognize implicit brands (e.g. "iPhone", "MacBook", "iPad", "AirPods" => Brand is "Apple"; "Galaxy" => "Samsung"; "Pixel" => "Google"; "Redmi"/"Poco" => "Xiaomi"; "Inspiron" => "Dell"; "Pavilion" => "HP"; "ThinkPad" => "Lenovo"). Never ask for Brand when the product name already implies it!
                   - Recognize OS ("Windows 11", "macOS"), Purpose ("Office", "Gaming", "Regular Use"), Graphics Card ("RTX", "Integrated"), RAM, Storage, Colour, etc.
                   - Always ask for EVERY missing key listed in "Suggested category spec keys" (including Purpose, RAM, Storage, Colour when listed) unless already specified or implied by their use case.
                2. Identify ONLY the MISSING product specifications & preferences from "Suggested category spec keys" (plus "Budget" if the user did not mention a price limit in their query). Do NOT ask for Expected Quantity, Delivery Location, or Expected Delivery Date in this first step — those delivery details will be asked last, after the user confirms their product preferences!
                3. Never ask again for a specification that is already clearly mentioned or implied in the query!
                4. Write a warm, concise, professional opening line like "I'd love to help you find the best match! Could you share your preferences for:" followed by bullet points ("• ") of ONLY the missing product specifications/preferences (and Budget if missing).

                User search query: %s
                Detected category: %s
                Suggested category spec keys: %s

                Return ONLY a JSON object:
                {
                  "needsClarification": true|false,
                  "reply": "...",
                  "detectedSpecs": {"Key": "Value"},
                  "missingFields": ["Expected Quantity", "Delivery Location", "Expected Delivery Date", ...],
                  "suggestedReplies": ["2-3 realistic short example answers tailored to this exact product"]
                }
                """.formatted(
                rawQuery,
                hasText(understanding.category()) ? understanding.category() : "General",
                understanding.targetSpecKeys() != null && !understanding.targetSpecKeys().isEmpty()
                        ? String.join(", ", understanding.targetSpecKeys())
                        : "Brand, Model/Specs"
        );

        JsonNode parsed = invokeGeminiJson(prompt);
        if (parsed == null || !parsed.isObject()) {
            return null;
        }

        String reply = getText(parsed, "reply");
        boolean needsClarification = parsed.path("needsClarification").asBoolean(true);

        Map<String, String> detected = new LinkedHashMap<>(deterministicDetected);
        JsonNode detNode = parsed.path("detectedSpecs");
        if (detNode.isObject()) {
            detNode.properties().forEach(e -> {
                String k = e.getKey() == null ? "" : e.getKey().trim();
                String v = e.getValue() == null || e.getValue().isNull() ? "" : e.getValue().asText("").trim();
                if (!k.isEmpty() && !v.isEmpty() && !v.equalsIgnoreCase("null")) {
                    detected.put(k, v);
                }
            });
        }

        List<String> missing = new ArrayList<>();
        JsonNode missNode = parsed.path("missingFields");
        if (missNode.isArray()) {
            for (JsonNode m : missNode) {
                String t = m.asText("").trim();
                if (!t.isEmpty()) missing.add(t);
            }
        }

        List<String> suggested = new ArrayList<>();
        JsonNode sugNode = parsed.path("suggestedReplies");
        if (sugNode.isArray()) {
            for (JsonNode s : sugNode) {
                String t = s.asText("").trim();
                if (!t.isEmpty() && suggested.size() < 3) suggested.add(t);
            }
        }

        if (needsClarification) {
            if (missing.isEmpty() && understanding.targetSpecKeys() != null) {
                for (String key : understanding.targetSpecKeys()) {
                    if (key.toLowerCase(Locale.ROOT).contains("quantity")) continue;
                    boolean alreadyDetected = detected.keySet().stream().anyMatch(k -> k.equalsIgnoreCase(key));
                    if (!alreadyDetected) missing.add(key);
                }
            }
            if (!detected.containsKey("Budget")
                    && missing.stream().noneMatch(m -> m.toLowerCase(Locale.ROOT).contains("budget") || m.toLowerCase(Locale.ROOT).contains("price"))) {
                missing.add("Budget");
            }
            // Keep Stage 1 focused purely on product preferences & budget; ask delivery details last.
            missing.removeIf(m -> {
                String ml = m.toLowerCase(Locale.ROOT);
                return ml.contains("expected quantity") || ml.contains("delivery location") || ml.contains("delivery date");
            });
            if (!hasText(reply)) {
                reply = "Could you share your product preferences so I can find the best match for you?";
            }
            if (!reply.contains("•") && !reply.contains("\n- ") && !missing.isEmpty()) {
                List<String> formattedMissing = missing.stream()
                        .map(this::formatMissingFieldWithSuggestion)
                        .toList();
                reply = reply.trim() + "\n• " + String.join("\n• ", formattedMissing);
            }
        }

        return new QueryRequirementAnalysis(
                needsClarification,
                hasText(reply) ? reply : "Please share any missing specifications, expected quantity, delivery location, and expected delivery date.",
                understanding.category(),
                Map.copyOf(detected),
                List.copyOf(missing),
                understanding.targetSpecKeys() != null ? understanding.targetSpecKeys() : List.of(),
                List.copyOf(suggested)
        );
    }

    private QueryRequirementAnalysis buildDeterministicRequirementAnalysis(
            String rawQuery,
            QueryUnderstanding understanding,
            Map<String, String> detected
    ) {
        List<String> missing = new ArrayList<>();
        if (understanding.targetSpecKeys() != null) {
            for (String key : understanding.targetSpecKeys()) {
                if (key.toLowerCase(Locale.ROOT).contains("quantity")) {
                    continue;
                }
                boolean alreadyDetected = detected.keySet().stream()
                        .anyMatch(k -> k.equalsIgnoreCase(key));
                if (!alreadyDetected) {
                    missing.add(key);
                }
            }
        }
        if (!detected.containsKey("Budget")) {
            missing.add("Budget");
        }

        StringBuilder reply = new StringBuilder();
        if (!detected.isEmpty()) {
            reply.append("I noted from your search: ");
            List<String> pairs = new ArrayList<>();
            detected.forEach((k, v) -> pairs.add(k + " (" + v + ")"));
            reply.append(String.join(", ", pairs)).append(".\n\n");
        }
        List<String> formattedMissing = missing.stream()
                .map(this::formatMissingFieldWithSuggestion)
                .toList();
        reply.append("Could you share your product preferences so I can find the best match for you?\n• ")
                .append(String.join("\n• ", formattedMissing));

        List<String> suggested = List.of(
                "Qty: 1, Delivery: Coimbatore, Within 3 days",
                "Qty: 5, Delivery: Chennai, Within 5 days"
        );

        return new QueryRequirementAnalysis(
                true,
                reply.toString(),
                understanding.category(),
                Map.copyOf(detected),
                List.copyOf(missing),
                understanding.targetSpecKeys() != null ? understanding.targetSpecKeys() : List.of(),
                suggested
        );
    }

    public AssistantChatResponse chatRefineSearch(AssistantChatRequest request) {
        if (request == null || !hasText(request.message())) {
            return new AssistantChatResponse(
                    "Tell me what product you are looking for and your preferred specifications, and I will find matching vendor quotes.",
                    false,
                    null,
                    List.of("A4 Size Paper", "Mobile Phones Under 20000", "Dell i5 Laptop"),
                    Map.of()
            );
        }

        if (isConfigured()) {
            try {
                AssistantChatResponse llmResponse = callGeminiForChat(request);
                if (llmResponse != null && hasText(llmResponse.reply())) {
                    return llmResponse;
                }
            } catch (Exception ex) {
                log.warn("Gemini assistant chat failed, using deterministic fallback: {}", ex.getMessage());
            }
        }

        return fallbackChatRefineSearch(request);
    }

    private AssistantChatResponse callGeminiForChat(AssistantChatRequest request) {
        StringBuilder historyText = new StringBuilder();
        if (request.history() != null) {
            for (AssistantChatRequest.ChatMessage msg : request.history()) {
                if (msg != null && hasText(msg.content())) {
                    historyText.append(msg.role() != null ? msg.role() : "user")
                            .append(": ")
                            .append(msg.content().trim())
                            .append("\n");
                }
            }
        }

        String prompt = """
                You are a friendly, consultative product advisor for an Indian price comparison platform who actually helps solve the buyer's problem.
                First read the user's current search query and conversation carefully. Some buyers know exact specs, while others describe their use case (e.g., "office purpose", "gaming", "regular use", "student") without knowing technical numbers — guide them warmly!
                Never ask again for any specification or requirement that is already mentioned in the query or earlier messages.
                Collect missing product specifications plus general enquiry details (Expected Quantity, Delivery Location, Expected Delivery Date) and then trigger the search.

                Current search query: %s
                Detected category: %s
                Target spec keys: %s
                Already confirmed specs (DO NOT drop or re-ask these): %s
                Conversation so far:
                %s
                Latest user message: %s

                Rules (STRICT TWO-STAGE ENQUIRY FLOW):
                1. Check the ENTIRE conversation (current search query + earlier user messages + latest user message) to see what has been provided so far.
                   - ONLY include in "collectedSpecs" the specifications the user ACTUALLY mentioned (or explicitly said "any"/"skip" for). NEVER invent or auto-add unmentioned specs like "Graphics Card: Integrated / Any" into "collectedSpecs"!
                   - If the user states a purpose like "office" or "regular use" and hasn't mentioned a Graphics Card, simply omit Graphics Card from your follow-up questions rather than adding it to "collectedSpecs".
                   - If the user states "gaming" or "video editing", keep "Graphics Card" in your follow-up questions.
                2. STAGE 1 — Product Preferences & Budget FIRST:
                   - First collect all missing product specifications from Target spec keys (and Budget if not yet mentioned).
                   - While ANY product specification is STILL missing (and the user hasn't clicked "Skip for now" or said "skip"/"any"), set "readyToSearch": false and ask ONLY for the remaining product specifications ("• " bullets). Do NOT ask for Expected Quantity, Delivery Location, or Expected Delivery Date yet!
                   - If the user clicks "Skip for now" while delivery details have NOT yet been asked, mark remaining product specs as "Any" and move to Stage 2 (ask for Expected Quantity, Delivery Location, Expected Delivery Date).
                3. STAGE 2 — Order & Delivery Details LAST (only AFTER Stage 1 product specs are complete):
                   - Once all product specifications & preferences are collected (or skipped), if expectedQuantity, deliveryLocation, or expectedDeliveryDate is STILL missing (and user hasn't clicked "Skip for now" on Stage 2), set "readyToSearch": false, warmly acknowledge their product configuration, and ask ONLY for:
                     • Expected Quantity
                     • Delivery Location
                     • Expected Delivery Date
                   - If the user clicks "Skip for now" when Stage 2 delivery details were already asked, set expectedQuantity=1, deliveryLocation="Pan India", expectedDeliveryDate="Flexible", and set "readyToSearch": true.
                4. Only when BOTH Stage 1 (product specs) AND Stage 2 (expectedQuantity, deliveryLocation, expectedDeliveryDate) are satisfied, set "readyToSearch": true, construct a clean "refinedQuery" (max 6-7 concise shopping keywords: product + concrete specs only; NEVER include "or", "any", "purpose", city, or date), populate "collectedSpecs", and confirm concisely in "reply".

                Return ONLY a JSON object:
                {
                  "reply": "...",
                  "readyToSearch": true|false,
                  "refinedQuery": "..." or null,
                  "suggestedReplies": ["..."],
                  "collectedSpecs": {"Key": "Value"},
                  "expectedQuantity": integer or null,
                  "deliveryLocation": "..." or null,
                  "expectedDeliveryDate": "..." or null
                }
                """.formatted(
                hasText(request.currentQuery()) ? request.currentQuery() : "None yet",
                hasText(request.resolvedCategory()) ? request.resolvedCategory() : "General",
                request.targetSpecKeys() != null && !request.targetSpecKeys().isEmpty()
                        ? String.join(", ", request.targetSpecKeys())
                        : "Brand, Specs",
                request.knownSpecs() != null && !request.knownSpecs().isEmpty()
                        ? toCompactJsonMap(request.knownSpecs())
                        : "(none yet)",
                historyText.isEmpty() ? "(none)" : historyText.toString(),
                request.message().trim()
        );

        JsonNode parsed = invokeGeminiJson(prompt);
        if (parsed == null || !parsed.isObject()) {
            return null;
        }

        String reply = getText(parsed, "reply");
        boolean readyToSearch = parsed.path("readyToSearch").asBoolean(false);
        String refinedQuery = getText(parsed, "refinedQuery");
        Integer expectedQty = parsed.has("expectedQuantity") && parsed.get("expectedQuantity").isNumber()
                ? parsed.get("expectedQuantity").asInt()
                : null;
        String deliveryLocation = getText(parsed, "deliveryLocation");
        String expectedDeliveryDate = getText(parsed, "expectedDeliveryDate");

        List<String> suggested = new ArrayList<>();
        JsonNode sugNode = parsed.path("suggestedReplies");
        if (sugNode.isArray()) {
            for (JsonNode s : sugNode) {
                String text = s.asText("").trim();
                if (!text.isEmpty() && suggested.size() < 4) {
                    suggested.add(text);
                }
            }
        }

        Map<String, String> collectedSpecs = new LinkedHashMap<>();
        if (request.knownSpecs() != null) {
            request.knownSpecs().forEach((k, v) -> {
                if (hasText(k) && hasText(v)) {
                    collectedSpecs.put(k.trim(), v.trim());
                }
            });
        }
        JsonNode specsNode = parsed.path("collectedSpecs");
        if (specsNode.isObject()) {
            specsNode.properties().forEach(entry -> {
                String k = entry.getKey() == null ? "" : entry.getKey().trim();
                String v = entry.getValue() == null || entry.getValue().isNull()
                        ? ""
                        : entry.getValue().asText("").trim();
                if (!k.isEmpty() && !v.isEmpty() && !v.equalsIgnoreCase("null")) {
                    collectedSpecs.put(k, v);
                }
            });
        }

        StringBuilder fullUserTextBuilder = new StringBuilder(hasText(request.currentQuery()) ? request.currentQuery().trim() : "");
        if (request.history() != null) {
            for (AssistantChatRequest.ChatMessage m : request.history()) {
                if (m != null && "user".equalsIgnoreCase(m.role()) && hasText(m.content())) {
                    fullUserTextBuilder.append(' ').append(m.content().trim());
                }
            }
        }
        fullUserTextBuilder.append(' ').append(request.message().trim());
        String fullUserText = fullUserTextBuilder.toString().trim();
        String fullUserLower = fullUserText.toLowerCase(Locale.ROOT);
        String latestLower = request.message().trim().toLowerCase(Locale.ROOT);
        boolean userClickedSkipForNow = latestLower.contains("skip for now") || latestLower.contains("skip remaining");

        if (!userClickedSkipForNow) {
            boolean userSaidAnyOrFlexible = fullUserLower.contains("flexible")
                    || fullUserLower.contains("doesn't matter")
                    || fullUserLower.contains("doesnt matter");
            if (hasText(expectedDeliveryDate)
                    && (expectedDeliveryDate.equalsIgnoreCase("flexible")
                    || expectedDeliveryDate.equalsIgnoreCase("any")
                    || expectedDeliveryDate.equalsIgnoreCase("not specified"))
                    && !userSaidAnyOrFlexible
                    && !Pattern.compile("\\b(?:any|skip)\\s+(?:expected\\s+)?(?:delivery\\s+)?date\\b").matcher(fullUserLower).find()) {
                expectedDeliveryDate = null;
            }
            if (hasText(deliveryLocation)
                    && (deliveryLocation.equalsIgnoreCase("pan india")
                    || deliveryLocation.equalsIgnoreCase("any")
                    || deliveryLocation.equalsIgnoreCase("india"))
                    && !fullUserLower.contains("pan india")
                    && !Pattern.compile("\\b(?:any|skip)\\s+(?:delivery\\s+)?location\\b").matcher(fullUserLower).find()) {
                deliveryLocation = null;
            }
            if (expectedQty != null && expectedQty == 1
                    && extractQuantityFromText(fullUserText) == null
                    && !fullUserLower.matches(".*\\b(1|one|single)\\b.*")
                    && !Pattern.compile("\\b(?:any|skip)\\s+(?:expected\\s+)?quantity\\b").matcher(fullUserLower).find()) {
                expectedQty = null;
            }
        }

        boolean deliveryAlreadyAsked = request.history() != null && request.history().stream()
                .filter(m -> m != null && "assistant".equalsIgnoreCase(m.role()) && hasText(m.content()))
                .anyMatch(m -> {
                    String lower = m.content().toLowerCase(Locale.ROOT);
                    return lower.contains("delivery date") && lower.contains("delivery location");
                });

        String purposeVal = collectedSpecs.entrySet().stream()
                .filter(e -> e.getKey().equalsIgnoreCase("Purpose"))
                .map(Map.Entry::getValue)
                .findFirst()
                .orElse("");
        boolean isOfficeOrRegular = purposeVal.toLowerCase(Locale.ROOT).matches(".*\\b(office|regular|basic|student|everyday|work)\\b.*");

        List<String> missingStage1 = new ArrayList<>();
        if (request.targetSpecKeys() != null) {
            for (String key : request.targetSpecKeys()) {
                String kl = key.toLowerCase(Locale.ROOT);
                if (kl.contains("quantity")) continue;
                if (kl.contains("graphics") && isOfficeOrRegular) continue;
                boolean hasKey = collectedSpecs.keySet().stream().anyMatch(k -> k.equalsIgnoreCase(key));
                if (!hasKey && !isSpecSkipped(fullUserLower, key)) {
                    missingStage1.add(key);
                }
            }
        }

        if (userClickedSkipForNow && !deliveryAlreadyAsked) {
            for (String key : missingStage1) {
                collectedSpecs.putIfAbsent(key, "Any");
            }
            missingStage1.clear();
        }

        if (!missingStage1.isEmpty() && !deliveryAlreadyAsked) {
            readyToSearch = false;
            String intro = extractEngagingIntro(reply);
            if (!hasText(intro) || intro.toLowerCase(Locale.ROOT).contains("delivery") || intro.toLowerCase(Locale.ROOT).contains("finalize")) {
                intro = missingStage1.size() == 1
                        ? "Almost there with your preferences! Could you also let me know your preferred:"
                        : "Great choices so far! Could you also share your preferences for:";
            }
            reply = intro + "\n• " + String.join("\n• ", missingStage1);
        } else if (readyToSearch && (!hasText(refinedQuery) || expectedQty == null || !hasText(deliveryLocation) || !hasText(expectedDeliveryDate))) {
            readyToSearch = false;
            List<String> stillMissing = new ArrayList<>();
            if (expectedQty == null) stillMissing.add("Expected Quantity");
            if (!hasText(deliveryLocation)) stillMissing.add("Delivery Location");
            if (!hasText(expectedDeliveryDate)) stillMissing.add("Expected Delivery Date");
            if (!stillMissing.isEmpty()) {
                String intro = extractEngagingIntro(reply);
                if (!hasText(intro) || intro.toLowerCase(Locale.ROOT).contains("all set") || intro.toLowerCase(Locale.ROOT).contains("searching")) {
                    intro = "Awesome! Lastly, please share your delivery details so I can check availability:";
                }
                reply = intro + "\n• " + String.join("\n• ", stillMissing);
            }
        }

        if (!readyToSearch && hasText(reply) && !reply.contains("•") && !reply.contains("\n- ")) {
            List<String> remaining = new ArrayList<>(missingStage1);
            if (remaining.isEmpty()) {
                if (expectedQty == null) remaining.add("Expected Quantity");
                if (!hasText(deliveryLocation)) remaining.add("Delivery Location");
                if (!hasText(expectedDeliveryDate)) remaining.add("Expected Delivery Date");
            }
            if (!remaining.isEmpty()) {
                reply = reply.trim() + "\n• " + String.join("\n• ", remaining);
            }
        }

        return new AssistantChatResponse(
                hasText(reply) ? reply : "Let me know the missing specifications, quantity, and delivery details to run your search.",
                readyToSearch,
                readyToSearch ? refinedQuery : null,
                List.copyOf(suggested),
                Map.copyOf(collectedSpecs),
                expectedQty,
                deliveryLocation,
                expectedDeliveryDate
        );
    }

    private AssistantChatResponse fallbackChatRefineSearch(AssistantChatRequest request) {
        String baseQuery = hasText(request.currentQuery()) ? request.currentQuery().trim() : "";
        StringBuilder userCombined = new StringBuilder(baseQuery);
        if (request.history() != null) {
            for (AssistantChatRequest.ChatMessage m : request.history()) {
                if (m != null && "user".equalsIgnoreCase(m.role()) && hasText(m.content())) {
                    userCombined.append(' ').append(m.content().trim());
                }
            }
        }
        String msg = request.message().trim();
        userCombined.append(' ').append(msg);
        String fullText = userCombined.toString().trim();
        String fullLower = fullText.toLowerCase(Locale.ROOT);

        Map<String, String> collectedSpecs = new LinkedHashMap<>();
        if (request.knownSpecs() != null) {
            request.knownSpecs().forEach((k, v) -> {
                if (hasText(k) && hasText(v)) {
                    collectedSpecs.put(k.trim(), v.trim());
                }
            });
        }
        extractDeterministicCategorySpecs(fullText, null, request.resolvedCategory(), collectedSpecs);

        boolean skipRemaining = msg.toLowerCase(Locale.ROOT).contains("skip for now")
                || msg.toLowerCase(Locale.ROOT).contains("skip remaining");

        boolean deliveryAlreadyAsked = request.history() != null && request.history().stream()
                .filter(m -> m != null && "assistant".equalsIgnoreCase(m.role()) && hasText(m.content()))
                .anyMatch(m -> {
                    String lower = m.content().toLowerCase(Locale.ROOT);
                    return lower.contains("delivery date") && lower.contains("delivery location");
                });

        List<String> missingSpecs = new ArrayList<>();
        if (request.targetSpecKeys() != null) {
            for (String key : request.targetSpecKeys()) {
                if (key.toLowerCase(Locale.ROOT).contains("quantity")) {
                    continue;
                }
                if ((skipRemaining && !deliveryAlreadyAsked) || isSpecSkipped(fullLower, key)) {
                    collectedSpecs.putIfAbsent(key, "Any");
                    continue;
                }
                boolean hasKey = collectedSpecs.keySet().stream().anyMatch(k -> k.equalsIgnoreCase(key));
                if (!hasKey && !mentionsSpecValue(fullLower, key)) {
                    missingSpecs.add(key);
                }
            }
        }

        Integer expectedQty = extractQuantityFromText(fullText);
        if (expectedQty == null && ((skipRemaining && deliveryAlreadyAsked) || Pattern.compile("(?i)\\bskip\\s+(?:expected\\s+)?quantity\\b").matcher(fullLower).find())) {
            expectedQty = 1;
        }
        if (expectedQty != null) {
            collectedSpecs.putIfAbsent("Quantity", String.valueOf(expectedQty));
        }
        String deliveryLocation = extractLocationFromText(fullText);
        if (!hasText(deliveryLocation) && ((skipRemaining && deliveryAlreadyAsked) || Pattern.compile("(?i)\\bskip\\s+(?:delivery\\s+)?location\\b").matcher(fullLower).find())) {
            deliveryLocation = "Pan India";
        }
        String expectedDeliveryDate = extractDeliveryDateFromText(fullText);
        if (!hasText(expectedDeliveryDate) && ((skipRemaining && deliveryAlreadyAsked) || Pattern.compile("(?i)\\bskip\\s+(?:expected\\s+)?(?:delivery\\s+)?date\\b").matcher(fullLower).find())) {
            expectedDeliveryDate = "Flexible";
        }

        // Stage 1: Ask missing product specs first (without delivery details)
        if (!missingSpecs.isEmpty()) {
            StringBuilder reply = new StringBuilder();
            if (!collectedSpecs.isEmpty()) {
                reply.append("Noted. Still needed for your product preferences:\n• ");
            } else {
                reply.append("Could you share your product preferences?\n• ");
            }
            reply.append(String.join("\n• ", missingSpecs));
            return new AssistantChatResponse(
                    reply.toString(),
                    false,
                    null,
                    List.of(),
                    Map.copyOf(collectedSpecs),
                    expectedQty,
                    deliveryLocation,
                    expectedDeliveryDate
            );
        }

        // Stage 2: Now ask for delivery & quantity details at the end
        List<String> missingDelivery = new ArrayList<>();
        if (expectedQty == null) {
            missingDelivery.add("Expected Quantity");
        }
        if (!hasText(deliveryLocation)) {
            missingDelivery.add("Delivery Location");
        }
        if (!hasText(expectedDeliveryDate)) {
            missingDelivery.add("Expected Delivery Date");
        }

        if (!missingDelivery.isEmpty()) {
            return new AssistantChatResponse(
                    "Great, your product preferences are set! Lastly, please share your order & delivery details:\n• "
                            + String.join("\n• ", missingDelivery),
                    false,
                    null,
                    List.of(),
                    Map.copyOf(collectedSpecs),
                    expectedQty,
                    deliveryLocation,
                    expectedDeliveryDate
            );
        }

        String refined = buildCleanRefinedQuery(baseQuery, collectedSpecs);
        return new AssistantChatResponse(
                "All set — searching vendors for \"" + refined + "\".",
                true,
                refined,
                List.of(),
                Map.copyOf(collectedSpecs),
                expectedQty,
                deliveryLocation,
                expectedDeliveryDate
        );
    }

    private Integer extractQuantityFromText(String text) {
        Matcher m = Pattern.compile("(?i)\\b(?:qty|quantity|pieces|pcs|reams?|sheets?|units?|packs?)\\s*[:=\\-]?\\s*(\\d{1,5})\\b|\\b(\\d{1,5})\\s*(?:pieces|pcs|reams?|sheets?|units?|packs?)\\b").matcher(text);
        if (m.find()) {
            String num = m.group(1) != null ? m.group(1) : m.group(2);
            try {
                int q = Integer.parseInt(num);
                return q > 0 ? q : null;
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private String extractLocationFromText(String text) {
        Matcher m = Pattern.compile("(?i)\\b(?:location|deliver(?:y)?\\s*(?:to|in|at)?|city)\\s*[:=\\-]?\\s*([a-zA-Z][a-zA-Z\\s]{2,24})").matcher(text);
        if (m.find()) {
            return capitalizeWords(m.group(1).split("[,\\n]")[0].trim());
        }
        Matcher city = Pattern.compile("(?i)\\b(coimbatore|chennai|bengaluru|bangalore|mumbai|delhi|hyderabad|pune|kolkata|ahmedabad|kochi|madurai|pan\\s*india)\\b").matcher(text);
        return city.find() ? capitalizeWords(city.group(1)) : null;
    }

    private String extractDeliveryDateFromText(String text) {
        Matcher m = Pattern.compile("(?i)\\b(within\\s+\\d+\\s+(?:days?|weeks?)|tomorrow|today|urgent|flexible|by\\s+[a-z0-9\\s]{3,18})\\b").matcher(text);
        return m.find() ? m.group(1).trim() : null;
    }

    private boolean isSpecSkipped(String lowerText, String specKey) {
        String keyLower = specKey.toLowerCase(Locale.ROOT).trim();
        if (keyLower.isEmpty()) return false;
        String escaped = Pattern.quote(keyLower);
        if (Pattern.compile("\\bskip\\s+" + escaped + "\\b").matcher(lowerText).find()) {
            return true;
        }
        if ((keyLower.equals("colour") || keyLower.equals("color"))
                && Pattern.compile("\\bskip\\s+(?:colou?r|preferred\\s+colou?r)\\b").matcher(lowerText).find()) {
            return true;
        }
        if (keyLower.equals("storage")
                && Pattern.compile("\\bskip\\s+storage(?:\\s+capacity)?\\b").matcher(lowerText).find()) {
            return true;
        }
        return false;
    }

    private boolean mentionsSpecValue(String lowerText, String specKey) {
        String keyLower = specKey.toLowerCase(Locale.ROOT);
        if (keyLower.contains("brand")) {
            return lowerText.matches(".*\\b(jk|orient|century|trident|samsung|vivo|apple|iphone|oneplus|realme|redmi|xiaomi|dell|hp|lenovo|asus|acer|milton|any)\\b.*");
        }
        if (keyLower.contains("ram")) {
            return lowerText.matches(".*\\b\\d{1,2}\\s*gb\\b.*");
        }
        if (keyLower.contains("storage")) {
            return lowerText.matches(".*\\b(64|128|256|512)\\s*gb|1\\s*tb\\b.*");
        }
        return lowerText.contains("any " + keyLower);
    }

    private String buildCleanRefinedQuery(String baseQuery, Map<String, String> specs) {
        StringBuilder sb = new StringBuilder(baseQuery);
        for (Map.Entry<String, String> entry : specs.entrySet()) {
            String k = entry.getKey().toLowerCase(Locale.ROOT);
            if (k.equals("quantity") || k.equals("size")) continue;
            String val = entry.getValue();
            if (hasText(val) && !sb.toString().toLowerCase(Locale.ROOT).contains(val.toLowerCase(Locale.ROOT))) {
                sb.append(' ').append(val);
            }
        }
        return sb.toString().trim();
    }

    public record OfferComparisonItem(
            String productName,
            String retailer,
            BigDecimal price,
            String currency,
            String availability,
            String stockNote,
            String deliveryInfo,
            Integer minimumOrderQty,
            Map<String, String> specifications
    ) {}

    public record UserRequirementsPayload(
            Map<String, String> requiredSpecs,
            Integer orderQuantity,
            String deliveryLocation,
            String expectedDeliveryDate,
            BigDecimal minPrice,
            BigDecimal maxPrice
    ) {}

    public record OfferComparisonRequest(
            String query,
            String resolvedCategory,
            UserRequirementsPayload userRequirements,
            List<OfferComparisonItem> offers
    ) {}

    public record ComparisonRow(
            String attribute,
            String yourRequirement,
            List<String> values,
            List<String> matchStatuses,
            boolean hasDifference
    ) {}

    public record OfferComparisonResponse(
            String summary,
            Integer recommendedOfferIndex,
            String recommendationReason,
            List<String> offerMatchSummaries,
            List<ComparisonRow> rows,
            boolean poweredByAi
    ) {}

    private static final Set<String> IGNORED_COMPARISON_SPEC_KEYS = Set.of(
            "article id", "contact number", "gst additional nob", "gst legal status",
            "gst nature of business", "gst registration date", "gst turnover",
            "verified gst number", "importer address", "importer name",
            "total number of employees", "product code", "sku", "no of ports",
            "function", "smartphone", "touchscreen", "design", "carrier",
            "broadband generation", "cellular network"
    );

    public OfferComparisonResponse compareOffersWithLlm(OfferComparisonRequest request) {
        if (request == null || request.offers() == null || request.offers().size() < 2) {
            return new OfferComparisonResponse(
                    "Select at least 2 offers to compare.",
                    null,
                    null,
                    List.of(),
                    List.of(),
                    false
            );
        }

        if (isConfigured()) {
            try {
                OfferComparisonResponse aiResponse = callGeminiForOfferComparison(request);
                if (aiResponse != null && aiResponse.rows() != null && !aiResponse.rows().isEmpty()) {
                    return aiResponse;
                }
            } catch (Exception ex) {
                log.warn("Gemini offer comparison failed, using deterministic fallback: {}", ex.getMessage());
            }
        }

        return buildDeterministicOfferComparison(request);
    }

    private OfferComparisonResponse callGeminiForOfferComparison(OfferComparisonRequest request) {
        List<OfferComparisonItem> offers = request.offers();
        StringBuilder offersJson = new StringBuilder("[\n");
        for (int i = 0; i < offers.size(); i++) {
            OfferComparisonItem offer = offers.get(i);
            Map<String, String> cleanSpecs = new LinkedHashMap<>();
            if (offer.specifications() != null) {
                offer.specifications().forEach((k, v) -> {
                    if (hasText(k) && hasText(v) && !IGNORED_COMPARISON_SPEC_KEYS.contains(k.trim().toLowerCase(Locale.ROOT))) {
                        cleanSpecs.put(k.trim(), v.trim());
                    }
                });
            }
            offersJson.append("  {")
                    .append("\"index\": ").append(i)
                    .append(", \"retailer\": \"").append(escapeJson(offer.retailer())).append("\"")
                    .append(", \"productName\": \"").append(escapeJson(offer.productName())).append("\"")
                    .append(", \"price\": ").append(offer.price() != null ? offer.price() : "null")
                    .append(", \"currency\": \"").append(escapeJson(firstNonBlank(offer.currency(), "INR"))).append("\"")
                    .append(", \"availability\": \"").append(escapeJson(offer.availability())).append("\"")
                    .append(", \"deliveryInfo\": \"").append(escapeJson(offer.deliveryInfo())).append("\"")
                    .append(", \"minimumOrderQty\": ").append(offer.minimumOrderQty() != null ? offer.minimumOrderQty() : 1)
                    .append(", \"specs\": ").append(toCompactJsonMap(cleanSpecs))
                    .append("}");
            if (i < offers.size() - 1) offersJson.append(",");
            offersJson.append("\n");
        }
        offersJson.append("]");

        Map<String, String> reqMap = flattenUserRequirements(request.userRequirements());
        String reqText = reqMap.isEmpty() ? "(none specified)" : toCompactJsonMap(reqMap);

        String prompt = """
                You are a helpful product comparison assistant for an Indian shopping comparison platform.
                Compare the selected vendor offers clearly and in plain, user-friendly language for a buyer.

                Search query: %s
                Category: %s
                User Requirements: %s
                Offers to compare (%d offers):
                %s

                Instructions:
                1. Ignore noisy seller metadata (like GST numbers, turnover, employee count, importer address, SKU, article IDs, phone numbers).
                2. Pick 8 to 14 clean, important buyer-facing attributes (e.g., Brand, Storage, RAM, Processor, Display, Camera, Battery, Colour, Operating System, Warranty, Delivery & Stock, plus ALL keys from User Requirements).
                3. Normalize messy values so they are easy to read and compare fairly:
                   - e.g. "12 Gigabyte (GB)" -> "12 GB", "1 Terabyte (TB)" -> "1 TB", "A19 pro chip" -> "A19 Pro".
                   - If an offer has multiple variants listed like "256 GB, 512 GB", show that clearly.
                4. For each row, set "yourRequirement" to the user's requested value (or null if the user didn't specify that attribute).
                5. For each row, set "matchStatuses" as an array of length %d using ONLY:
                   - "MATCH" if the offer satisfies the user's requirement for that row
                   - "MISMATCH" if the offer conflicts with the user's requirement
                   - "PARTIAL" if partially matching / multiple variants listed
                   - "NEUTRAL" if no user requirement was set for that row or offer didn't specify it
                6. Write a concise, friendly "summary" (2-3 sentences) explaining the key differences, price vs spec trade-offs, and which option best fits the user's requirements.
                7. Set "recommendedOfferIndex" (0-based integer) and a short "recommendationReason", plus "offerMatchSummaries" (1 short label per offer, e.g. "Matches 3/4 requirements" or "Lowest price").

                Return ONLY a valid JSON object:
                {
                  "summary": "...",
                  "recommendedOfferIndex": 0,
                  "recommendationReason": "...",
                  "offerMatchSummaries": ["..."],
                  "rows": [
                    {
                      "attribute": "Storage",
                      "yourRequirement": "512 GB",
                      "values": ["1 TB", "256 GB / 512 GB"],
                      "matchStatuses": ["MISMATCH", "PARTIAL"],
                      "hasDifference": true
                    }
                  ]
                }
                """.formatted(
                firstNonBlank(request.query(), "Product"),
                firstNonBlank(request.resolvedCategory(), "General"),
                reqText,
                offers.size(),
                offersJson.toString(),
                offers.size()
        );

        JsonNode parsed = invokeGeminiJson(prompt);
        if (parsed == null || !parsed.isObject()) {
            return null;
        }

        String summary = getText(parsed, "summary");
        Integer recIdx = parsed.has("recommendedOfferIndex") && parsed.get("recommendedOfferIndex").isNumber()
                ? parsed.get("recommendedOfferIndex").asInt()
                : null;
        if (recIdx != null && (recIdx < 0 || recIdx >= offers.size())) {
            recIdx = null;
        }
        String recReason = getText(parsed, "recommendationReason");

        List<String> offerMatchSummaries = new ArrayList<>();
        JsonNode sumNode = parsed.path("offerMatchSummaries");
        if (sumNode.isArray()) {
            for (JsonNode s : sumNode) {
                offerMatchSummaries.add(s.asText("").trim());
            }
        }
        while (offerMatchSummaries.size() < offers.size()) {
            offerMatchSummaries.add("");
        }

        List<ComparisonRow> rows = new ArrayList<>();
        JsonNode rowsNode = parsed.path("rows");
        if (rowsNode.isArray()) {
            for (JsonNode r : rowsNode) {
                String attr = getText(r, "attribute");
                if (!hasText(attr)) continue;
                String yourReq = getText(r, "yourRequirement");

                List<String> vals = new ArrayList<>();
                JsonNode valNode = r.path("values");
                if (valNode.isArray()) {
                    for (JsonNode v : valNode) {
                        vals.add(v.isNull() ? null : (hasText(v.asText("")) ? v.asText("").trim() : null));
                    }
                }
                while (vals.size() < offers.size()) vals.add(null);

                List<String> statuses = new ArrayList<>();
                JsonNode stNode = r.path("matchStatuses");
                if (stNode.isArray()) {
                    for (JsonNode st : stNode) {
                        String s = st.asText("NEUTRAL").trim().toUpperCase(Locale.ROOT);
                        statuses.add(s);
                    }
                }
                while (statuses.size() < offers.size()) statuses.add("NEUTRAL");

                boolean hasDiff = r.path("hasDifference").asBoolean(false);
                rows.add(new ComparisonRow(attr, yourReq, List.copyOf(vals), List.copyOf(statuses), hasDiff));
            }
        }

        if (rows.isEmpty()) {
            return null;
        }

        return new OfferComparisonResponse(
                hasText(summary) ? summary : "Comparison ready across " + offers.size() + " offers.",
                recIdx,
                recReason,
                List.copyOf(offerMatchSummaries.subList(0, offers.size())),
                List.copyOf(rows),
                true
        );
    }

    private OfferComparisonResponse buildDeterministicOfferComparison(OfferComparisonRequest request) {
        List<OfferComparisonItem> offers = request.offers();
        Map<String, String> reqMap = flattenUserRequirements(request.userRequirements());

        Set<String> allKeys = new LinkedHashSet<>(reqMap.keySet());
        for (OfferComparisonItem offer : offers) {
            if (offer.specifications() != null) {
                offer.specifications().forEach((k, v) -> {
                    if (hasText(k) && hasText(v) && !IGNORED_COMPARISON_SPEC_KEYS.contains(k.trim().toLowerCase(Locale.ROOT))) {
                        allKeys.add(k.trim());
                    }
                });
            }
        }

        List<ComparisonRow> rows = new ArrayList<>();
        for (String key : allKeys) {
            String reqVal = reqMap.entrySet().stream()
                    .filter(e -> e.getKey().equalsIgnoreCase(key))
                    .map(Map.Entry::getValue)
                    .findFirst()
                    .orElse(null);

            List<String> vals = new ArrayList<>();
            List<String> statuses = new ArrayList<>();
            Set<String> distinct = new LinkedHashSet<>();

            for (OfferComparisonItem offer : offers) {
                String val = null;
                if (offer.specifications() != null) {
                    val = offer.specifications().entrySet().stream()
                            .filter(e -> e.getKey() != null && e.getKey().trim().equalsIgnoreCase(key) && hasText(e.getValue()))
                            .map(e -> e.getValue().trim())
                            .findFirst()
                            .orElse(null);
                }
                if (val == null && key.equalsIgnoreCase("Expected Quantity")) {
                    val = offer.minimumOrderQty() != null ? "Min " + offer.minimumOrderQty() : "Min 1";
                } else if (val == null && (key.equalsIgnoreCase("Delivery Location") || key.equalsIgnoreCase("Expected Delivery Date"))) {
                    val = offer.deliveryInfo();
                }

                vals.add(val);
                if (hasText(val)) {
                    distinct.add(val.toLowerCase(Locale.ROOT).replaceAll("\\s+", ""));
                }

                if (!hasText(reqVal)) {
                    statuses.add("NEUTRAL");
                } else if (reqVal.equalsIgnoreCase("any") || reqVal.equalsIgnoreCase("flexible")) {
                    statuses.add(hasText(val) ? "MATCH" : "NEUTRAL");
                } else if (!hasText(val)) {
                    statuses.add("NEUTRAL");
                } else if (val.toLowerCase(Locale.ROOT).contains(reqVal.toLowerCase(Locale.ROOT))) {
                    statuses.add("MATCH");
                } else {
                    statuses.add("MISMATCH");
                }
            }

            rows.add(new ComparisonRow(key, reqVal, List.copyOf(vals), List.copyOf(statuses), distinct.size() > 1));
        }

        List<String> offerSummaries = new ArrayList<>();
        int bestIdx = 0;
        int bestScore = -1;
        for (int i = 0; i < offers.size(); i++) {
            int matches = 0;
            for (ComparisonRow row : rows) {
                if ("MATCH".equals(row.matchStatuses().get(i))) matches++;
            }
            if (matches > bestScore) {
                bestScore = matches;
                bestIdx = i;
            }
            offerSummaries.add(reqMap.isEmpty() ? "Available offer" : matches + "/" + reqMap.size() + " matched");
        }

        String summary = reqMap.isEmpty()
                ? "Side-by-side comparison of " + offers.size() + " selected offers."
                : "Compared " + offers.size() + " offers against your " + reqMap.size() + " requirement(s). "
                        + offers.get(bestIdx).retailer() + " matches " + bestScore + " requirement(s).";

        return new OfferComparisonResponse(
                summary,
                bestIdx,
                reqMap.isEmpty() ? "Competitive option among selected vendors." : "Best match for your specified requirements.",
                List.copyOf(offerSummaries),
                List.copyOf(rows),
                false
        );
    }

    private Map<String, String> flattenUserRequirements(UserRequirementsPayload payload) {
        Map<String, String> map = new LinkedHashMap<>();
        if (payload == null) return map;
        if (payload.requiredSpecs() != null) {
            payload.requiredSpecs().forEach((k, v) -> {
                if (hasText(k) && hasText(v)) {
                    map.put(k.trim(), v.trim());
                }
            });
        }
        if (payload.orderQuantity() != null && payload.orderQuantity() > 0) {
            map.put("Expected Quantity", String.valueOf(payload.orderQuantity()));
        }
        if (hasText(payload.deliveryLocation())) {
            map.put("Delivery Location", payload.deliveryLocation().trim());
        }
        if (hasText(payload.expectedDeliveryDate())) {
            map.put("Expected Delivery Date", payload.expectedDeliveryDate().trim());
        }
        if (payload.maxPrice() != null && payload.minPrice() != null) {
            map.put("Price", "₹" + payload.minPrice().stripTrailingZeros().toPlainString()
                    + " – ₹" + payload.maxPrice().stripTrailingZeros().toPlainString());
        } else if (payload.maxPrice() != null) {
            map.put("Price", "Under ₹" + payload.maxPrice().stripTrailingZeros().toPlainString());
        } else if (payload.minPrice() != null) {
            map.put("Price", "Above ₹" + payload.minPrice().stripTrailingZeros().toPlainString());
        }
        return map;
    }

    private String toCompactJsonMap(Map<String, String> map) {
        StringBuilder sb = new StringBuilder("{");
        int i = 0;
        for (Map.Entry<String, String> e : map.entrySet()) {
            if (i++ > 0) sb.append(", ");
            sb.append("\"").append(escapeJson(e.getKey())).append("\": \"")
                    .append(escapeJson(e.getValue())).append("\"");
        }
        sb.append("}");
        return sb.toString();
    }

    private String escapeJson(String value) {
        if (value == null) return "";
        return value.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", " ")
                .replace("\r", " ");
    }

    public String explainMissingRequirements(
            String query,
            SearchRequest request,
            List<ProductOfferResponse> similarOffers
    ) {
        if (request == null || similarOffers == null || similarOffers.isEmpty()) {
            return null;
        }
        Map<String, String> activeSpecs = new LinkedHashMap<>();
        if (request.requiredSpecs() != null) {
            request.requiredSpecs().forEach((k, v) -> {
                if (hasText(k) && hasText(v) && !v.equalsIgnoreCase("any") && !v.equalsIgnoreCase("flexible")) {
                    activeSpecs.put(k.trim(), v.trim());
                }
            });
        }
        if (activeSpecs.isEmpty() && request.resolvedOrderQuantity() <= 1) {
            return null;
        }

        if (isConfigured()) {
            try {
                String llmExplanation = callGeminiForMissingExplanation(query, request, activeSpecs, similarOffers);
                if (hasText(llmExplanation)) {
                    return llmExplanation;
                }
            } catch (Exception ex) {
                log.warn("Gemini missing-requirement explanation failed, using deterministic fallback: {}", ex.getMessage());
            }
        }

        return buildDeterministicMissingExplanation(activeSpecs, request, similarOffers);
    }

    private String callGeminiForMissingExplanation(
            String query,
            SearchRequest request,
            Map<String, String> activeSpecs,
            List<ProductOfferResponse> similarOffers
    ) {
        StringBuilder sampleOffers = new StringBuilder();
        int limit = Math.min(8, similarOffers.size());
        for (int i = 0; i < limit; i++) {
            ProductOfferResponse o = similarOffers.get(i);
            sampleOffers.append("- ")
                    .append(firstNonBlank(o.retailer(), "Vendor"))
                    .append(": ")
                    .append(firstNonBlank(o.productName(), "Product"));
            if (o.specifications() != null && !o.specifications().isEmpty()) {
                sampleOffers.append(" | Specs: ").append(toCompactJsonMap(o.specifications()));
            }
            if (o.minimumOrderQty() != null && o.minimumOrderQty() > 1) {
                sampleOffers.append(" | MOQ: ").append(o.minimumOrderQty());
            }
            sampleOffers.append("\n");
        }

        String prompt = """
                You are a helpful product search assistant.
                The user searched for "%s" with these specific requirements:
                - Specifications: %s
                - Expected Quantity: %d
                - Delivery Location: %s
                - Expected Delivery Date: %s

                None of the fetched vendor listings matched ALL requirements at once. Here are the closest similar products found:
                %s

                Write ONE short, simple, everyday sentence (max 20 words) for a normal shopper — no robotic or technical phrasing.
                Example style: "Couldn't find Black Colour or 20 Bundles — the closest options below are white 120 GSM A4 packs."
                Note: 1000ml equals 1L, 1000g equals 1kg, etc. — do not treat equivalent units as missing.
                Return ONLY a JSON object: {"explanation": "..."}
                """.formatted(
                firstNonBlank(query, "this product"),
                activeSpecs.isEmpty() ? "(none)" : toCompactJsonMap(activeSpecs),
                request.resolvedOrderQuantity(),
                firstNonBlank(request.deliveryLocation(), "Any"),
                firstNonBlank(request.expectedDeliveryDate(), "Flexible"),
                sampleOffers.toString()
        );

        JsonNode parsed = invokeGeminiJson(prompt);
        return parsed != null && parsed.isObject() ? getText(parsed, "explanation") : null;
    }

    private String buildDeterministicMissingExplanation(
            Map<String, String> activeSpecs,
            SearchRequest request,
            List<ProductOfferResponse> similarOffers
    ) {
        List<String> missingAcrossAll = new ArrayList<>();
        List<String> matchedSome = new ArrayList<>();

        for (Map.Entry<String, String> entry : activeSpecs.entrySet()) {
            String key = entry.getKey();
            String val = entry.getValue();
            String valLower = val.toLowerCase(Locale.ROOT);
            boolean anyMatch = similarOffers.stream().anyMatch(o -> {
                String combined = (firstNonBlank(o.productName(), "") + " "
                        + firstNonBlank(o.description(), "") + " "
                        + (o.specifications() != null ? String.join(" ", o.specifications().values()) : ""))
                        .toLowerCase(Locale.ROOT);
                return combined.contains(valLower);
            });
            if (anyMatch) {
                matchedSome.add(key + " (" + val + ")");
            } else {
                missingAcrossAll.add(key + " (" + val + ")");
            }
        }

        if (missingAcrossAll.isEmpty()) {
            return "No single listing matched all specs together — closest options are shown below.";
        }
        return "Couldn't find " + String.join(", ", missingAcrossAll) + " — closest options are shown below.";
    }

    private String extractEngagingIntro(String reply) {
        if (!hasText(reply)) {
            return null;
        }
        String withoutBullets = reply.split("\\r?\\n\\s*[•\\-*]")[0];
        int inlineBullet = withoutBullets.indexOf("•");
        if (inlineBullet > 0) {
            withoutBullets = withoutBullets.substring(0, inlineBullet);
        }
        return withoutBullets.trim();
    }

    private String formatMissingFieldWithSuggestion(String field) {
        if (!hasText(field) || field.contains("(")) {
            return field;
        }
        return switch (field.trim().toLowerCase(Locale.ROOT)) {
            case "brand" -> "Brand (e.g., Dell, HP, Apple, Samsung, Any)";
            case "purpose" -> "Purpose (e.g., Office, Gaming, Regular Use, Student)";
            case "operating system" -> "Operating System (e.g., Windows 11, macOS)";
            case "processor" -> "Processor (e.g., Intel i5/i7, AMD Ryzen 5/7)";
            case "ram" -> "RAM (e.g., 8GB regular, 16GB multitasking)";
            case "storage" -> "Storage (e.g., 256GB, 512GB SSD, 1TB)";
            case "graphics card" -> "Graphics Card (e.g., Integrated for office, RTX for gaming)";
            case "display size" -> "Display Size (e.g., 14 inch, 15.6 inch)";
            case "colour", "color" -> "Colour (e.g., Black, Silver, Any)";
            case "gsm" -> "GSM (e.g., 75 GSM, 80 GSM, 120 GSM)";
            case "pack size" -> "Pack Size (e.g., 500 sheets, 5 reams)";
            case "capacity" -> "Capacity (e.g., 500ml, 1 Litre)";
            case "material" -> "Material (e.g., Stainless Steel, Plastic)";
            case "insulation" -> "Insulation (e.g., Hot & Cold, Normal)";
            case "camera" -> "Camera (e.g., 48MP, 50MP, 108MP)";
            case "battery" -> "Battery (e.g., 5000mAh)";
            case "expected quantity" -> "Expected Quantity (e.g., 1, 5, 10)";
            case "delivery location" -> "Delivery Location (e.g., Chennai, Coimbatore, Pan India)";
            case "expected delivery date" -> "Expected Delivery Date (e.g., Within 3 days, Flexible)";
            default -> field;
        };
    }

    private String stripMarkdownCodeFences(String raw) {
        String trimmed = raw.trim();
        if (trimmed.startsWith("```")) {
            trimmed = trimmed.replaceFirst("^```(?:json)?\\s*", "");
            trimmed = trimmed.replaceFirst("\\s*```$", "");
        }
        return trimmed.trim();
    }

    private BigDecimal parsePositiveDecimal(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        try {
            BigDecimal val = node.isNumber()
                    ? node.decimalValue()
                    : new BigDecimal(node.asText("").replace(",", "").trim());
            return val.compareTo(BigDecimal.ZERO) > 0 ? val : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private String capitalizeWords(String value) {
        String[] parts = value.trim().toLowerCase(Locale.ROOT).split("\\s+");
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            if (!part.isEmpty()) {
                if (!sb.isEmpty()) sb.append(' ');
                sb.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
            }
        }
        return sb.toString();
    }

    private String getText(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (value.isMissingNode() || value.isNull()) {
            return null;
        }
        String text = value.asText();
        return text.isBlank() ? null : text.trim();
    }

    private String firstNonBlank(String... values) {
        for (String v : values) {
            if (hasText(v)) return v;
        }
        return null;
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
