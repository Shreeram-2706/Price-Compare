
package com.pricecompare.pricecompare_backend.service;

import com.pricecompare.pricecompare_backend.entity.Product;
import com.pricecompare.pricecompare_backend.repository.ProductRepository;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class ProductMatchingService {

    private static final Set<String> STOP_WORDS = Set.of(
            "the", "and", "for", "with", "from",
            "new", "best", "buy", "online",
            "product", "original", "genuine",
            "pack", "pcs", "piece", "pieces",
            "mobile", "phone", "smartphone", "ram", "rom",
            "internal", "storage", "memory"
    );

    private static final Pattern COMPACT_UNIT_PATTERN =
            Pattern.compile("(\\d+(?:\\.\\d+)?)\\s+(gb|tb|mb|ml|l|litre|liter|litres|liters|kg|g|mah|w|hz)\\b");

    private static final Pattern CAPACITY_PATTERN =
            Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*(ml|l|litre|liter|litres|liters)\\b");

    private static final Pattern MEMORY_SPEC_PATTERN =
            Pattern.compile("\\b(\\d+(?:\\.\\d+)?)\\s*(gb|tb)\\b");

    private static final Pattern PROCESSOR_PATTERN = Pattern.compile(
            "\\b((?:core\\s+)?i[3579](?:-\\d{4,5}[a-z]{0,2})?|ryzen\\s+[3579]|apple\\s+m[1-5](?:\\s+(?:pro|max|ultra))?|m[1-5]\\s+(?:pro|max|ultra)|snapdragon\\s+\\d+[a-z]?|dimensity\\s+\\d+|helio\\s+[a-z]?\\d+|exynos\\s+\\d+)\\b"
    );

    private static final Pattern DISPLAY_SIZE_PATTERN = Pattern.compile(
            "\\b(\\d{1,2}(?:\\.\\d+)?)\\s*(?:inch|inches)\\b"
    );

    private static final Set<String> VARIANT_MODIFIER_TOKENS = Set.of(
            "pro", "max", "plus", "ultra", "lite", "mini", "se", "fe", "neo", "air"
    );

    private final ProductRepository productRepository;

    public ProductMatchingService(ProductRepository productRepository) {
        this.productRepository = productRepository;
    }

    public Optional<Product> findMatchingProduct(String productName) {

        if (productName == null || productName.isBlank()) {
            return Optional.empty();
        }

        String normalized = normalize(productName);

        Optional<Product> exactMatch =
                productRepository.findFirstByNameIgnoreCase(
                        productName.trim()
                );

        if (exactMatch.isPresent()) {
            return exactMatch;
        }

        Set<String> incomingTokens = tokenize(normalized);

        if (incomingTokens.isEmpty()) {
            return Optional.empty();
        }

        List<Product> candidates = new ArrayList<>();

        // Search using the most informative tokens.
        List<String> searchTokens = incomingTokens.stream()
                .filter(token -> token.length() >= 3)
                .sorted(Comparator.comparingInt(String::length).reversed())
                .limit(3)
                .toList();

        for (String token : searchTokens) {
            candidates.addAll(
                    productRepository.findTop100ByNameContainingIgnoreCase(
                            token
                    )
            );
        }

        Map<Long, Product> uniqueCandidates = new LinkedHashMap<>();

        for (Product candidate : candidates) {
            uniqueCandidates.put(candidate.getId(), candidate);
        }

        Product bestMatch = null;
        double bestScore = 0.0;

        for (Product candidate : uniqueCandidates.values()) {

            double score = calculateSimilarity(
                    incomingTokens,
                    tokenize(normalize(candidate.getName())),
                    productName,
                    candidate.getName()
            );

            if (score > bestScore) {
                bestScore = score;
                bestMatch = candidate;
            }
        }

        // Conservative threshold to avoid merging unrelated products.
        if (bestMatch != null && bestScore >= 0.78) {
            return Optional.of(bestMatch);
        }

        return Optional.empty();
    }

    private double calculateSimilarity(
            Set<String> firstTokens,
            Set<String> secondTokens,
            String firstName,
            String secondName
    ) {

        if (firstTokens.isEmpty() || secondTokens.isEmpty()) {
            return 0.0;
        }

        // Reject products with conflicting capacities.
        String firstCapacity = extractCapacity(firstName);
        String secondCapacity = extractCapacity(secondName);

        if (firstCapacity != null
                && secondCapacity != null
                && !firstCapacity.equals(secondCapacity)) {
            return 0.0;
        }

        // Reject products with conflicting storage/RAM specs when both specify them.
        Set<String> firstMemory = extractMemorySpecs(firstName);
        Set<String> secondMemory = extractMemorySpecs(secondName);

        if (!firstMemory.isEmpty()
                && !secondMemory.isEmpty()
                && !firstMemory.equals(secondMemory)) {
            return 0.0;
        }

        // Reject products with conflicting processor generations/tiers.
        String firstProcessor = extractProcessor(firstName);
        String secondProcessor = extractProcessor(secondName);
        if (firstProcessor != null
                && secondProcessor != null
                && !firstProcessor.equals(secondProcessor)) {
            return 0.0;
        }

        // Reject products with conflicting variant modifiers (e.g. Pro vs Pro Max vs standard).
        Set<String> firstModifiers = extractVariantModifiers(firstTokens);
        Set<String> secondModifiers = extractVariantModifiers(secondTokens);
        if (!firstModifiers.equals(secondModifiers)) {
            return 0.0;
        }

        // Reject products with conflicting display/screen dimensions when both specify them.
        String firstDisplay = extractDisplaySize(firstName);
        String secondDisplay = extractDisplaySize(secondName);
        if (firstDisplay != null
                && secondDisplay != null
                && !firstDisplay.equals(secondDisplay)) {
            return 0.0;
        }

        // Reject products with conflicting alphanumeric model codes (e.g. T2x vs Y28s).
        Set<String> firstModelCodes = extractAlphanumericModelCodes(firstTokens);
        Set<String> secondModelCodes = extractAlphanumericModelCodes(secondTokens);
        if (!firstModelCodes.isEmpty()
                && !secondModelCodes.isEmpty()
                && !firstModelCodes.equals(secondModelCodes)) {
            return 0.0;
        }

        Set<String> intersection = new HashSet<>(firstTokens);
        intersection.retainAll(secondTokens);

        Set<String> union = new HashSet<>(firstTokens);
        union.addAll(secondTokens);

        double jaccard =
                (double) intersection.size() / union.size();

        double dice =
                (2.0 * intersection.size())
                        / (firstTokens.size() + secondTokens.size());

        double score = (jaccard * 0.4) + (dice * 0.6);

        // Matching capacity increases confidence.
        if (firstCapacity != null
                && firstCapacity.equals(secondCapacity)) {
            score += 0.15;
        }

        return Math.min(score, 1.0);
    }

    private Set<String> tokenize(String value) {

        Set<String> tokens = new HashSet<>();

        for (String token : value.split("\\s+")) {

            if (token.length() < 2 || STOP_WORDS.contains(token)) {
                continue;
            }

            tokens.add(token);
        }

        return tokens;
    }

    private String normalize(String value) {

        if (value == null) {
            return "";
        }

        String cleaned = value.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9.\\s]", " ")
                .replaceAll("\\s+", " ")
                .trim();

        return COMPACT_UNIT_PATTERN.matcher(cleaned).replaceAll("$1$2");
    }

    private Set<String> extractMemorySpecs(String value) {

        if (value == null) {
            return Set.of();
        }

        Matcher matcher = MEMORY_SPEC_PATTERN.matcher(
                value.toLowerCase(Locale.ROOT)
        );

        Set<String> specs = new HashSet<>();
        while (matcher.find()) {
            specs.add(matcher.group(1) + matcher.group(2));
        }

        return specs;
    }

    private String extractCapacity(String value) {

        if (value == null) {
            return null;
        }

        Matcher matcher = CAPACITY_PATTERN.matcher(
                value.toLowerCase(Locale.ROOT)
        );

        if (!matcher.find()) {
            return null;
        }

        double amount = Double.parseDouble(matcher.group(1));
        String unit = matcher.group(2);

        if (unit.equals("l")
                || unit.startsWith("litre")
                || unit.startsWith("liter")) {
            amount *= 1000;
        }

        return String.valueOf((long) amount) + "ml";
    }

    private String extractProcessor(String value) {
        if (value == null) {
            return null;
        }
        Matcher matcher = PROCESSOR_PATTERN.matcher(value.toLowerCase(Locale.ROOT));
        return matcher.find() ? matcher.group(1).replaceAll("\\s+", " ").trim() : null;
    }

    private String extractDisplaySize(String value) {
        if (value == null) {
            return null;
        }
        Matcher matcher = DISPLAY_SIZE_PATTERN.matcher(value.toLowerCase(Locale.ROOT));
        return matcher.find() ? matcher.group(1) + "inch" : null;
    }

    private Set<String> extractVariantModifiers(Set<String> tokens) {
        Set<String> modifiers = new HashSet<>();
        for (String token : tokens) {
            if (VARIANT_MODIFIER_TOKENS.contains(token)) {
                modifiers.add(token);
            }
        }
        return modifiers;
    }

    private Set<String> extractAlphanumericModelCodes(Set<String> tokens) {
        Set<String> codes = new HashSet<>();
        for (String token : tokens) {
            if (token.matches(".*[a-z].*")
                    && token.matches(".*\\d.*")
                    && !token.matches("\\d+(?:\\.\\d+)?(?:g|gb|tb|mb|ml|l|kg|mah|w|hz|mp|k|px|cm|mm|inch)")) {
                codes.add(token);
            }
        }
        return codes;
    }
}
