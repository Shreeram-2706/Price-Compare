package com.pricecompare.pricecompare_backend.service;

import com.pricecompare.pricecompare_backend.integration.provider.ProviderProduct;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderSearchResult;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

@Service
public class SearchRelevanceService {

    private static final Logger log = LoggerFactory.getLogger(SearchRelevanceService.class);

    private static final Pattern COMPACT_UNIT_PATTERN = Pattern.compile("(\\d+)\\s+(gb|tb|mb|ml|l|kg|g|mah|w|hz|inch|inches|cm|mm)\\b");

    private static final Set<String> STOP_WORDS = Set.of(
            "a", "an", "the", "for", "with", "and",
            "of", "in", "on", "to", "by", "online",
            "buy", "best", "price", "product"
    );

    private static final Set<String> OPTIONAL_CATEGORY_TERMS = Set.of("mobile", "phone", "smartphone", "cellphone", "handset", "device");

    private static final Set<String> ACCESSORY_SINGLE_TERMS = Set.of("pouch", "holster", "tempered", "protector", "digitizer");

    private static final List<String> ACCESSORY_PHRASES = List.of(
            "back cover", "flip cover", "leather cover", "silicone cover",
            "mobile cover", "phone cover", "laptop cover", "tablet cover",
            "back case", "silicone case", "tpu case", "phone case", "mobile case", "bumper case",
            "tempered glass", "screen guard", "screen protector",
            "lens protector", "camera guard", "skin sticker",
            "charging cable", "data cable", "usb cable",
            "travel adapter", "wall charger", "car charger",
            "mobile stand", "phone stand", "phone holder",
            "replacement screen", "replacement battery", "display combo", "touch glass"
    );

    private static final Set<String> QUERY_ACCESSORY_KEYWORDS = Set.of(
            "cover", "case", "pouch", "holster", "skin", "sticker",
            "tempered", "protector", "guard", "bumper", "glass",
            "charger", "cable", "adapter", "dock", "stand", "holder",
            "lcd", "display", "battery", "panel", "folder", "digitizer"
    );

    private static final Set<String> CROSS_BORDER_PROXY_DOMAINS = Set.of("ubuy.co.in", "ubuy.com", "desertcart.in", "desertcart.com");

    private static final Set<String> FOREIGN_COUNTRY_TLDS = Set.of(
            ".eg", ".pk", ".ae", ".sa", ".uk", ".de", ".fr", ".it",
            ".es", ".nl", ".jp", ".au", ".ca", ".sg", ".my", ".bd", ".np"
    );

    private static final List<String> UNWANTED_LISTING_SIGNALS = List.of(
            "refurbished", "refurb", "renewed", "reconditioned",
            "pre-owned", "preowned", "pre owned", "second hand", "secondhand",
            "open box", "open-box", "unboxed", "demo unit", "display unit",
            "certified pre", "grade a", "grade b", "superb condition",
            "verizon", "t-mobile", "at&t", "sprint", "xfinity",
            "custom 24k gold", "diamond incrustation"
    );

    private static final List<String> TITLE_ONLY_UNWANTED_SIGNALS = List.of(
            "emi:"
    );

    private static final Set<String> REFURBISHED_USED_VENDORS = Set.of(
            "cashify", "gameloot", "cellbuddy", "sahivalue",
            "controlz", "xtracover", "2gud", "yaantra", "budli"
    );

    private static final Pattern USED_CONDITION_PATTERN = Pattern.compile("\\bused\\b(?!\\s+(?:for|in|to|as|by|with|on|at)\\b)");

    private static final Set<String> QUERY_ALLOWS_UNWANTED = Set.of("refurbished", "renewed", "used", "second", "secondhand", "emi", "gold");

    private static final Map<String, Set<String>> SYNONYMS = Map.ofEntries(
            Map.entry("bottle", Set.of(
                    "bottle", "bottles", "flask", "flasks",
                    "sipper", "sippers", "thermos", "thermosteel",
                    "tumbler", "tumblers"
            )),
            Map.entry("phone", Set.of("phone", "smartphone", "mobile", "handset")),
            Map.entry("mobile", Set.of("mobile", "phone", "smartphone", "handset")),
            Map.entry("laptop", Set.of("laptop", "notebook", "ultrabook", "chromebook")),
            Map.entry("earbuds", Set.of("earbuds", "earphones", "tws", "airpods")),
            Map.entry("earphones", Set.of("earphones", "earbuds", "tws", "headset")),
            Map.entry("headphones", Set.of("headphones", "headset", "earphones")),
            Map.entry("tv", Set.of("tv", "television", "smart tv")),
            Map.entry("fridge", Set.of("fridge", "refrigerator")),
            Map.entry("refrigerator", Set.of("refrigerator", "fridge")),
            Map.entry("camera", Set.of("camera", "cam", "cctv", "webcam")),
            Map.entry("cam", Set.of("cam", "camera", "cctv", "webcam"))
    );

    public List<ProviderSearchResult> filterRelevantResults(String query, List<ProviderSearchResult> providerResults) {
        if (providerResults == null || providerResults.isEmpty()) {
            return List.of();
        }

        boolean hasCompetingCpu = query != null
                && query.toLowerCase(Locale.ROOT).matches(".*\\b(?:intel|i[3579])\\b.*")
                && query.toLowerCase(Locale.ROOT).matches(".*\\b(?:amd|ryzen)\\b.*");
        boolean hasAlternativeOr = (query != null && query.toLowerCase(Locale.ROOT).matches(".*\\bor\\b.*")) || hasCompetingCpu;
        List<String> queryTerms = tokenize(query).stream()
                .filter(term -> !term.equals("or") && !term.equals("and") && !term.equals("any"))
                .toList();
        if (queryTerms.isEmpty()) {
            return providerResults;
        }

        List<String> coreTerms = queryTerms.stream()
                .filter(term -> !OPTIONAL_CATEGORY_TERMS.contains(term))
                .toList();

        List<String> requiredTerms = coreTerms.size() >= 2 ? coreTerms : queryTerms;
        boolean queryTargetsAccessory = queryTerms.stream().anyMatch(QUERY_ACCESSORY_KEYWORDS::contains);
        boolean queryAllowsUnwanted = queryTerms.stream().anyMatch(QUERY_ALLOWS_UNWANTED::contains);

        List<ProviderSearchResult> filteredResults = new ArrayList<>();

        for (ProviderSearchResult result : providerResults) {
            if (result == null || result.products() == null) {
                filteredResults.add(result);
                continue;
            }

            List<ProviderProduct> nonAccessoryProducts = result.products().stream()
                    .filter(product -> product != null && hasText(product.productTitle()))
                    .filter(product -> isRegionalRetailListing(product, queryAllowsUnwanted))
                    .filter(product -> queryTargetsAccessory || !isAccessory(normalize(product.productTitle())))
                    .toList();

            int minRequiredMatches = computeMinimumMatches(requiredTerms.size());

            List<String> modelCodeTerms = hasAlternativeOr
                    ? List.of()
                    : requiredTerms.stream()
                            .filter(this::isStrictModelCode)
                            .toList();

            List<ProviderProduct> relevantProducts = nonAccessoryProducts.stream()
                    .filter(product -> matchesAllModelCodes(product, modelCodeTerms))
                    .filter(product -> countMatchedTerms(product, requiredTerms) >= minRequiredMatches)
                    .toList();

            if (relevantProducts.isEmpty() && !nonAccessoryProducts.isEmpty() && requiredTerms.size() >= 3) {
                relevantProducts = nonAccessoryProducts.stream()
                        .filter(product -> matchesAllModelCodes(product, modelCodeTerms))
                        .filter(product -> countMatchedTerms(product, requiredTerms) >= 2)
                        .toList();
            }

            if (relevantProducts.isEmpty() && !nonAccessoryProducts.isEmpty()) {
                relevantProducts = nonAccessoryProducts.stream()
                        .filter(product -> countMatchedTerms(product, requiredTerms) >= 1)
                        .toList();
            }

            log.info(
                    "Relevance filter for provider '{}': kept {} of {} products for query '{}'",
                    result.providerName(),
                    relevantProducts.size(),
                    result.products().size(),
                    query
            );

            filteredResults.add(
                    new ProviderSearchResult(
                            result.providerName(),
                            result.searchQuery(),
                            relevantProducts,
                            result.retrievedAt(),
                            result.successful(),
                            result.errorMessage()
                    )
            );
        }
        return filteredResults;
    }

    private int computeMinimumMatches(int termCount) {
        if (termCount <= 2) {
            return termCount;
        }
        return (int) Math.ceil(termCount * 0.60);
    }

    private boolean isStrictModelCode(String term) {
        if (term == null || term.length() < 2) {
            return false;
        }
        boolean hasLetters = term.matches(".*[a-z].*");
        boolean hasDigits = term.matches(".*\\d.*");
        if (!hasLetters || !hasDigits) {
            return false;
        }
        return !term.matches("\\d+(?:g|gb|tb|mb|ml|l|kg|mah|w|hz|mp|k|px|fps|rpm|va|ah|cm|mm|ft|in)");
    }

    private boolean matchesAllModelCodes(ProviderProduct product, List<String> modelCodeTerms) {
        if (modelCodeTerms.isEmpty()) {
            return true;
        }
        String title = normalize(product.productTitle());
        String compactTitle = title.replace(" ", "");
        Set<String> titleTokens = new HashSet<>(Arrays.asList(title.split("\\s+")));
        for (String modelCode : modelCodeTerms) {
            if (!matchesTerm(modelCode, title, compactTitle, titleTokens)) {
                return false;
            }
        }
        return true;
    }

    private boolean isRegionalRetailListing(ProviderProduct product, boolean queryAllowsUnwanted) {
        String merchant = product.merchantName() == null
                ? ""
                : product.merchantName().trim().toLowerCase(Locale.ROOT);
        String domain = product.merchantDomain() == null
                ? ""
                : product.merchantDomain().trim().toLowerCase(Locale.ROOT);
        String titleLower = product.productTitle().toLowerCase(Locale.ROOT);
        String descLower = product.description() == null
                ? ""
                : product.description().toLowerCase(Locale.ROOT);
        String urlLower = product.productUrl() == null
                ? ""
                : product.productUrl().toLowerCase(Locale.ROOT);

        if (merchant.contains("buyhatke") || domain.contains("buyhatke") || urlLower.contains("buyhatke")) {
            return false;
        }

        for (String proxyDomain : CROSS_BORDER_PROXY_DOMAINS) {
            if (merchant.contains(proxyDomain) || domain.endsWith(proxyDomain)) {
                return false;
            }
        }

        for (String foreignTld : FOREIGN_COUNTRY_TLDS) {
            if (merchant.endsWith(foreignTld) || domain.endsWith(foreignTld)) {
                return false;
            }
        }

        if (!queryAllowsUnwanted) {
            for (String refurbVendor : REFURBISHED_USED_VENDORS) {
                if (merchant.contains(refurbVendor) || domain.contains(refurbVendor) || urlLower.contains(refurbVendor)) {
                    return false;
                }
            }
            for (String signal : UNWANTED_LISTING_SIGNALS) {
                if (titleLower.contains(signal) || descLower.contains(signal) || urlLower.contains(signal)) {
                    return false;
                }
            }
            for (String titleSignal : TITLE_ONLY_UNWANTED_SIGNALS) {
                if (titleLower.contains(titleSignal)) {
                    return false;
                }
            }
            if (USED_CONDITION_PATTERN.matcher(titleLower).find()) {
                return false;
            }
        }

        return true;
    }

    private boolean isAccessory(String normalizedTitle) {
        Set<String> titleTokens = new HashSet<>(Arrays.asList(normalizedTitle.split("\\s+")));
        for (String accessory : ACCESSORY_SINGLE_TERMS) {
            if (titleTokens.contains(accessory)) {
                return true;
            }
        }
        for (String phrase : ACCESSORY_PHRASES) {
            if (normalizedTitle.contains(phrase)) {
                return true;
            }
        }
        return false;
    }

    private int countMatchedTerms(ProviderProduct product, List<String> requiredTerms) {
        String title = normalize(product.productTitle());
        String compactTitle = title.replace(" ", "");
        Set<String> titleTokens = new HashSet<>(Arrays.asList(title.split("\\s+")));

        int matches = 0;
        for (String term : requiredTerms) {
            if (matchesTerm(term, title, compactTitle, titleTokens)) {
                matches++;
            }
        }
        return matches;
    }

    private boolean matchesTerm(
            String term,
            String title,
            String compactTitle,
            Set<String> titleTokens
    ) {
        Set<String> acceptedTerms = SYNONYMS.getOrDefault(term, Set.of(term));
        boolean isAlphanumericCode = term.matches(".*\\d.*") && term.matches(".*[a-z].*");

        for (String candidate : acceptedTerms) {
            if (title.contains(candidate)) {
                return true;
            }
            if ((isAlphanumericCode || candidate.length() >= 4) && compactTitle.contains(candidate)) {
                return true;
            }
        }

        if (term.length() >= 4 && !isAlphanumericCode) {
            for (String token : titleTokens) {
                if (token.length() >= 4 && token.charAt(0) == term.charAt(0) && similarity(term, token) >= 0.70) {
                    return true;
                }
            }
        }

        return false;
    }

    private double similarity(String first, String second) {
        int maxLen = Math.max(first.length(), second.length());
        if (maxLen == 0) {
            return 1.0;
        }
        return 1.0 - ((double) levenshteinDistance(first, second) / maxLen);
    }

    private int levenshteinDistance(String a, String b) {
        int[] prev = new int[b.length() + 1];
        int[] curr = new int[b.length() + 1];

        for (int j = 0; j <= b.length(); j++) {
            prev[j] = j;
        }

        for (int i = 1; i <= a.length(); i++) {
            curr[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                curr[j] = Math.min(Math.min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] temp = prev;
            prev = curr;
            curr = temp;
        }

        return prev[b.length()];
    }

    private List<String> tokenize(String value) {
        if (!hasText(value)) {
            return List.of();
        }

        return List.of(normalize(value).split("\\s+"))
                .stream()
                .filter(term -> !term.isBlank())
                .filter(term -> !STOP_WORDS.contains(term))
                .distinct()
                .toList();
    }

    private String normalize(String value) {
        if (value == null) {
            return "";
        }

        String cleaned = Normalizer.normalize(value.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .replaceAll("[^a-z0-9\\s]", " ")
                .replaceAll("\\s+", " ")
                .trim();

        return COMPACT_UNIT_PATTERN.matcher(cleaned).replaceAll("$1$2");
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
