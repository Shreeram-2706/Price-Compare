package com.pricecompare.pricecompare_backend.service;

import com.pricecompare.pricecompare_backend.discovery.DiscoveryOrchestrator;
import com.pricecompare.pricecompare_backend.discovery.DiscoveryRequest;
import com.pricecompare.pricecompare_backend.dto.request.SearchRequest;
import com.pricecompare.pricecompare_backend.dto.response.ProcurementSummaryResponse;
import com.pricecompare.pricecompare_backend.dto.response.ProductComparisonResponse;
import com.pricecompare.pricecompare_backend.dto.response.ProductOfferResponse;
import com.pricecompare.pricecompare_backend.dto.response.SearchResponse;
import com.pricecompare.pricecompare_backend.entity.SearchExecution;
import com.pricecompare.pricecompare_backend.enums.SearchStatus;
import com.pricecompare.pricecompare_backend.enums.SortOption;
import com.pricecompare.pricecompare_backend.exception.ProviderIntegrationException;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderSearchResult;
import com.pricecompare.pricecompare_backend.matching.MatchClassification;
import com.pricecompare.pricecompare_backend.matching.NormalizedVendorData;
import com.pricecompare.pricecompare_backend.matching.OfferMatchEvaluation;
import com.pricecompare.pricecompare_backend.matching.ProcurementComparisonService;
import com.pricecompare.pricecompare_backend.matching.SpecificationExtractorService;
import com.pricecompare.pricecompare_backend.matching.SpecificationNormalizer;
import com.pricecompare.pricecompare_backend.matching.VendorDataNormalizer;
import com.pricecompare.pricecompare_backend.matching.WeightedProductMatcherService;
import com.pricecompare.pricecompare_backend.repository.SearchExecutionRepository;
import com.pricecompare.pricecompare_backend.scraping.GenericScrapingEngine;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

@Service
public class SearchService {

    private static final Logger log = LoggerFactory.getLogger(SearchService.class);

    private final SearchExecutionRepository searchRepository;
    private final DiscoveryOrchestrator discoveryOrchestrator;
    private final SearchResultPersistenceService persistenceService;
    private final SearchRelevanceService searchRelevanceService;
    private final GenericScrapingEngine genericScrapingEngine;
    private final QueryCleaningService queryCleaningService;
    private final GeminiLlmService geminiLlmService;
    private final WeightedProductMatcherService weightedProductMatcherService;
    private final VendorDataNormalizer vendorDataNormalizer;
    private final ProcurementComparisonService procurementComparisonService;

    public SearchService(
            SearchExecutionRepository searchRepository,
            DiscoveryOrchestrator discoveryOrchestrator,
            SearchResultPersistenceService persistenceService,
            SearchRelevanceService searchRelevanceService,
            GenericScrapingEngine genericScrapingEngine,
            QueryCleaningService queryCleaningService,
            GeminiLlmService geminiLlmService
    ) {
        this(
                searchRepository,
                discoveryOrchestrator,
                persistenceService,
                searchRelevanceService,
                genericScrapingEngine,
                queryCleaningService,
                geminiLlmService,
                createDefaultMatcher(),
                new VendorDataNormalizer(),
                new ProcurementComparisonService()
        );
    }

    @Autowired
    public SearchService(
            SearchExecutionRepository searchRepository,
            DiscoveryOrchestrator discoveryOrchestrator,
            SearchResultPersistenceService persistenceService,
            SearchRelevanceService searchRelevanceService,
            GenericScrapingEngine genericScrapingEngine,
            QueryCleaningService queryCleaningService,
            GeminiLlmService geminiLlmService,
            WeightedProductMatcherService weightedProductMatcherService,
            VendorDataNormalizer vendorDataNormalizer,
            ProcurementComparisonService procurementComparisonService
    ) {
        this.searchRepository = searchRepository;
        this.discoveryOrchestrator = discoveryOrchestrator;
        this.persistenceService = persistenceService;
        this.searchRelevanceService = searchRelevanceService;
        this.genericScrapingEngine = genericScrapingEngine;
        this.queryCleaningService = queryCleaningService;
        this.geminiLlmService = geminiLlmService;
        this.weightedProductMatcherService = weightedProductMatcherService;
        this.vendorDataNormalizer = vendorDataNormalizer;
        this.procurementComparisonService = procurementComparisonService;
    }

    private static WeightedProductMatcherService createDefaultMatcher() {
        SpecificationNormalizer normalizer = new SpecificationNormalizer();
        return new WeightedProductMatcherService(new SpecificationExtractorService(normalizer), normalizer);
    }

    public SearchResponse search(SearchRequest request) {

        String query = request.query().trim();
        GeminiLlmService.QueryUnderstanding understanding = geminiLlmService.understandQuery(query);
        String cleanedQuery = queryCleaningService.cleanForSearch(
                hasText(understanding.searchQuery()) ? understanding.searchQuery() : query
        );

        SearchExecution execution = new SearchExecution();

        execution.setQuery(query);
        execution.setStatus(SearchStatus.IN_PROGRESS);
        execution.setStartedAt(Instant.now());

        execution = searchRepository.save(execution);

        try {

            boolean bulkPriority = request.isBulkPriority();

            DiscoveryRequest discoveryRequest = new DiscoveryRequest(
                    cleanedQuery,
                    "in",
                    "India",
                    "English",
                    bulkPriority,
                    request.resolvedOrderQuantity(),
                    List.of()
            );

            List<ProviderSearchResult> providerResults =
                    discoveryOrchestrator.discoverAsProviderResults(discoveryRequest)
                            .block(Duration.ofSeconds(90));

            if (providerResults == null) {
                throw new ProviderIntegrationException("Vendor discovery returned no response.");
            }

            if (providerResults.isEmpty()) {
                log.info("No discovery adapters returned results for searchId={} (Phase 1 foundation state).", execution.getId());
            }

            List<ProviderSearchResult> relevantResults = searchRelevanceService.filterRelevantResults(cleanedQuery, providerResults);

            List<ProviderSearchResult> enrichedResults = genericScrapingEngine.enrichDiscoveredOffers(relevantResults);

            List<ProviderSearchResult> llmEnrichedResults = geminiLlmService.enrichSpecifications(enrichedResults, understanding);

            List<ProductOfferResponse> offers = persistenceService.persistResults(execution.getId(), llmEnrichedResults);

            List<ProductOfferResponse> budgetFilteredOffers = filterByPriceBudget(
                    offers,
                    understanding.minPrice(),
                    understanding.maxPrice()
            );

            List<ProductOfferResponse> sanitizedOffers = filterPriceOutliers(budgetFilteredOffers).stream()
                    .filter(offer -> offer.availability() != com.pricecompare.pricecompare_backend.enums.OfferAvailability.OUT_OF_STOCK)
                    .toList();

            List<ProductOfferResponse> sortedOffers = capOffersPerRetailer(
                            sortOffers(sanitizedOffers, request.sortBy()),
                            15,
                            25
                    );

            List<OfferMatchEvaluation> evaluations = sortedOffers.stream()
                    .map(offer -> {
                        NormalizedVendorData vendor = vendorDataNormalizer.normalize(offer);
                        return weightedProductMatcherService.evaluateOffer(offer, vendor, request);
                    })
                    .toList();

            List<ProductOfferResponse> exactOffers = new ArrayList<>();
            List<ProductOfferResponse> similarOffers = new ArrayList<>();
            for (OfferMatchEvaluation eval : evaluations) {
                if (eval.classification() == MatchClassification.EXACT_MATCH) {
                    exactOffers.add(eval.offer());
                } else if (eval.classification() == MatchClassification.COMPATIBLE_ALTERNATIVE) {
                    similarOffers.add(eval.offer());
                }
            }
            // Fallback to existing exact/similar splitter if all offers were filtered or no structured specs matched
            if (exactOffers.isEmpty() && similarOffers.isEmpty() && !sortedOffers.isEmpty()) {
                SplitOffers legacySplit = splitExactAndSimilarOffers(sortedOffers, request);
                exactOffers.addAll(legacySplit.exactOffers());
                similarOffers.addAll(legacySplit.similarOffers());
            }

            ProcurementSummaryResponse procurementSummary = procurementComparisonService.buildSummary(
                    evaluations,
                    request.resolvedOrderQuantity()
            );

            List<ProductComparisonResponse> comparisons = groupOffersByProduct(exactOffers, request.sortBy());
            List<ProductComparisonResponse> similarComparisons = groupOffersByProduct(similarOffers, request.sortBy());
            String missingExplanation = exactOffers.isEmpty() && !similarOffers.isEmpty()
                    ? geminiLlmService.explainMissingRequirements(cleanedQuery, request, similarOffers)
                    : null;

            SearchExecution completedExecution = searchRepository.findById(execution.getId()).orElseThrow(() -> new IllegalStateException("Search execution could not be found."));

            return new SearchResponse(
                    completedExecution.getId(),
                    query,
                    completedExecution.getStatus(),
                    comparisons.size(),
                    exactOffers.size(),
                    comparisons,
                    completedExecution.getCreatedAt(),
                    understanding.category(),
                    understanding.minPrice(),
                    understanding.maxPrice(),
                    understanding.targetSpecKeys(),
                    similarOffers.size(),
                    similarComparisons,
                    missingExplanation,
                    procurementSummary
            );

        } catch (RuntimeException exception) {
            execution.setStatus(SearchStatus.FAILED);
            execution.setCompletedAt(Instant.now());
            searchRepository.save(execution);
            throw exception;
        }
    }

    private record SplitOffers(List<ProductOfferResponse> exactOffers, List<ProductOfferResponse> similarOffers) {}

    private SplitOffers splitExactAndSimilarOffers(List<ProductOfferResponse> offers, SearchRequest request) {
        if (offers == null || offers.isEmpty() || request == null) {
            return new SplitOffers(offers == null ? List.of() : offers, List.of());
        }

        Map<String, String> requiredSpecs = request.requiredSpecs();
        if (requiredSpecs == null || requiredSpecs.isEmpty()) {
            return new SplitOffers(offers, List.of());
        }

        Map<String, String> productSpecFilters = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : requiredSpecs.entrySet()) {
            String key = entry.getKey() == null ? "" : entry.getKey().trim();
            String val = entry.getValue() == null ? "" : entry.getValue().trim();
            String lowerKey = key.toLowerCase(Locale.ROOT);
            if (key.isEmpty() || val.isEmpty()
                    || lowerKey.contains("quantity")
                    || lowerKey.contains("location")
                    || lowerKey.contains("delivery")
                    || lowerKey.contains("budget")
                    || lowerKey.contains("price")
                    || lowerKey.contains("cost")
                    || lowerKey.contains("purpose")
                    || lowerKey.contains("use case")
                    || lowerKey.contains("usage")) {
                continue;
            }
            String lowerVal = val.toLowerCase(Locale.ROOT);
            if (!lowerVal.equals("any")
                    && !lowerVal.equals("flexible")
                    && !lowerVal.equals("not specified")
                    && !lowerVal.equals("no preference")
                    && !lowerVal.equals("none")
                    && !lowerVal.equals("n/a")
                    && !lowerVal.equals("skip")
                    && !lowerVal.equals("skipped")
                    && !lowerVal.contains("integrated / any")) {
                productSpecFilters.put(key, val);
            }
        }

        if (productSpecFilters.isEmpty()) {
            return new SplitOffers(offers, List.of());
        }

        List<ProductOfferResponse> exact = new ArrayList<>();
        record ScoredSimilar(ProductOfferResponse offer, int matchCount, int originalIndex) {}
        List<ScoredSimilar> similarScored = new ArrayList<>();

        int requiredQuantity = request.resolvedOrderQuantity();
        for (int i = 0; i < offers.size(); i++) {
            ProductOfferResponse offer = offers.get(i);
            int matchedCount = countMatchedRequiredSpecs(offer, productSpecFilters);
            boolean quantitySatisfied = offer.minimumOrderQty() == null || offer.minimumOrderQty() <= requiredQuantity;
            boolean stockSatisfied = offer.availability() != com.pricecompare.pricecompare_backend.enums.OfferAvailability.OUT_OF_STOCK;
            if (matchedCount == productSpecFilters.size() && quantitySatisfied && stockSatisfied) {
                exact.add(offer);
            } else {
                similarScored.add(new ScoredSimilar(offer, matchedCount, i));
            }
        }

        List<ProductOfferResponse> similar = similarScored.stream()
                .sorted(Comparator.comparingInt(ScoredSimilar::matchCount).reversed()
                        .thenComparingInt(ScoredSimilar::originalIndex))
                .map(ScoredSimilar::offer)
                .toList();

        return new SplitOffers(exact, similar);
    }

    private int countMatchedRequiredSpecs(ProductOfferResponse offer, Map<String, String> filters) {
        StringBuilder searchable = new StringBuilder();
        if (hasText(offer.productName())) searchable.append(offer.productName()).append(' ');
        if (hasText(offer.description())) searchable.append(offer.description()).append(' ');
        if (offer.specifications() != null) {
            offer.specifications().values().forEach(v -> {
                if (hasText(v)) searchable.append(v).append(' ');
            });
        }
        String hayLower = searchable.toString().toLowerCase(Locale.ROOT);
        String haySpaced = hayLower.replaceAll("[^a-z0-9]+", " ").trim();

        int matched = 0;
        for (Map.Entry<String, String> entry : filters.entrySet()) {
            String filterKey = entry.getKey().toLowerCase(Locale.ROOT).trim();
            String desired = entry.getValue().toLowerCase(Locale.ROOT)
                    .replaceAll("\\b(?:size|colou?r)\\b", " ")
                    .replaceAll("\\s+", " ")
                    .trim();
            if (desired.isEmpty()) {
                continue;
            }
            String explicitSpecValue = findExplicitSpecValue(offer.specifications(), filterKey);
            if (hasText(explicitSpecValue)
                    && !explicitSpecValue.equalsIgnoreCase("unknown")
                    && !explicitSpecValue.equalsIgnoreCase("n/a")
                    && !explicitSpecValue.equalsIgnoreCase("not specified")) {
                String explicitLower = explicitSpecValue.toLowerCase(Locale.ROOT);
                String explicitSpaced = explicitLower.replaceAll("[^a-z0-9]+", " ").trim();
                if (matchesSpecValueWithBoundaries(explicitLower, explicitSpaced, desired)) {
                    matched++;
                }
                continue;
            }
            if (matchesSpecValueWithBoundaries(hayLower, haySpaced, desired)) {
                matched++;
            }
        }
        return matched;
    }

    private String findExplicitSpecValue(Map<String, String> specifications, String filterKey) {
        if (specifications == null || specifications.isEmpty() || !hasText(filterKey)) {
            return null;
        }
        for (Map.Entry<String, String> spec : specifications.entrySet()) {
            if (spec.getKey() != null && spec.getKey().trim().equalsIgnoreCase(filterKey) && hasText(spec.getValue())) {
                return spec.getValue().trim();
            }
        }
        return null;
    }

    private boolean matchesSpecValueWithBoundaries(String hayLower, String haySpaced, String desired) {
        // Split digit->letter boundaries (e.g., "120gsm" -> "120 gsm", "16gb" -> "16 gb") while keeping "a4" / "i5" intact
        String spacedDesired = desired
                .replaceAll("(?<=\\d)(?=[a-z])", " ")
                .replaceAll("[^a-z0-9]+", " ")
                .trim();
        if (spacedDesired.isEmpty()) {
            return false;
        }
        String[] tokens = spacedDesired.split("\\s+");
        // Quote each token separately so \\s* works as regex whitespace (e.g. "8 GB" matches "8GB" and "8 GB", not "128GB")
        StringBuilder flexBuilder = new StringBuilder("(?<![a-z0-9])");
        for (int i = 0; i < tokens.length; i++) {
            if (i > 0) {
                flexBuilder.append("\\s*");
            }
            flexBuilder.append(java.util.regex.Pattern.quote(tokens[i]));
        }
        flexBuilder.append("(?![a-z0-9])");
        java.util.regex.Pattern exactUnitOrPhrase = java.util.regex.Pattern.compile(flexBuilder.toString());
        if (exactUnitOrPhrase.matcher(haySpaced).find() || exactUnitOrPhrase.matcher(hayLower).find()) {
            return true;
        }

        if (tokens.length <= 1) {
            return false;
        }
        for (String tok : tokens) {
            if (tok.isEmpty()) {
                continue;
            }
            java.util.regex.Pattern tokPattern = java.util.regex.Pattern.compile(
                    "(?<![a-z0-9])" + java.util.regex.Pattern.quote(tok) + "(?![a-z0-9])"
            );
            if (!tokPattern.matcher(haySpaced).find()) {
                return false;
            }
        }
        return true;
    }

    private List<ProductOfferResponse> filterByPriceBudget(
            List<ProductOfferResponse> offers,
            BigDecimal minPrice,
            BigDecimal maxPrice
    ) {
        if (offers == null || (minPrice == null && maxPrice == null)) {
            return offers == null ? List.of() : offers;
        }
        return offers.stream()
                .filter(offer -> offer.price() != null && offer.price().compareTo(BigDecimal.ZERO) > 0)
                .filter(offer -> minPrice == null || offer.price().compareTo(minPrice) >= 0)
                .filter(offer -> maxPrice == null || offer.price().compareTo(maxPrice) <= 0)
                .toList();
    }

    private List<ProductOfferResponse> filterPriceOutliers(List<ProductOfferResponse> offers) {
        if (offers == null || offers.size() < 3) {
            return offers == null ? List.of() : offers;
        }

        List<BigDecimal> prices = offers.stream()
                .map(ProductOfferResponse::price)
                .filter(Objects::nonNull)
                .filter(p -> p.compareTo(BigDecimal.ZERO) > 0)
                .sorted()
                .toList();

        if (prices.size() < 3) {
            return offers;
        }

        BigDecimal medianPrice = prices.get(prices.size() / 2);
        if (medianPrice.compareTo(new BigDecimal("1000")) < 0) {
            return offers;
        }

        BigDecimal minAllowedPrice = medianPrice.multiply(new BigDecimal("0.20"));

        return offers.stream().filter(offer -> offer.price() == null || offer.price().compareTo(minAllowedPrice) >= 0)
                .toList();
    }

    private List<ProductOfferResponse> capOffersPerRetailer(List<ProductOfferResponse> offers, int maxRetailOffers, int maxSupplierOffers) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        List<ProductOfferResponse> capped = new ArrayList<>();

        for (ProductOfferResponse offer : offers) {
            String key = normalize(offer.retailer());
            int count = counts.getOrDefault(key, 0);
            int limit = offer.wholesaleSupplier() ? maxSupplierOffers : maxRetailOffers;
            if (count < limit) {
                counts.put(key, count + 1);
                capped.add(offer);
            }
        }
        return capped;
    }

    private List<ProductOfferResponse> sortOffers(List<ProductOfferResponse> offers, SortOption sortOption) {
        Comparator<ProductOfferResponse> comparator;
        if (sortOption == null) {
            sortOption = SortOption.PRICE_LOW_TO_HIGH;
        }

        switch (sortOption) {
            case PRICE_HIGH_TO_LOW:
                comparator = Comparator.comparing(ProductOfferResponse::price, Comparator.nullsLast(Comparator.reverseOrder()));
                break;

            case DISCOUNT_HIGH_TO_LOW:
                comparator = Comparator.comparing(this::calculateDiscount, Comparator.nullsLast(Comparator.reverseOrder()));
                break;

            case NEWEST:
                comparator = Comparator.comparing(ProductOfferResponse::lastVerifiedAt, Comparator.nullsLast(Comparator.reverseOrder()));
                break;

            case PRICE_LOW_TO_HIGH:
            default:
                comparator = Comparator.comparing(ProductOfferResponse::price, Comparator.nullsLast(Comparator.naturalOrder()));
                break;
        }

        return offers.stream()
                .sorted(comparator)
                .toList();
    }

    private List<ProductComparisonResponse> groupOffersByProduct(List<ProductOfferResponse> offers, SortOption sortOption) {
        Map<String, List<ProductOfferResponse>> groupedOffers = new LinkedHashMap<>();

        for (ProductOfferResponse offer : offers) {
            String key = normalize(offer.productName()) + "|" + normalize(offer.currency());
            groupedOffers.computeIfAbsent(key, ignored -> new ArrayList<>()).add(offer);
        }

        List<ProductComparisonResponse> comparisons = new ArrayList<>();
        for (List<ProductOfferResponse> productOffers : groupedOffers.values()) {
            BigDecimal lowestPrice = productOffers.stream()
                    .map(ProductOfferResponse::price)
                    .filter(Objects::nonNull)
                    .min(BigDecimal::compareTo)
                    .orElse(null);

            BigDecimal highestPrice = productOffers.stream()
                    .map(ProductOfferResponse::price)
                    .filter(Objects::nonNull)
                    .max(BigDecimal::compareTo)
                    .orElse(null);

            String imageUrl = productOffers.stream()
                    .map(ProductOfferResponse::imageUrl)
                    .filter(this::hasText)
                    .findFirst()
                    .orElse(null);

            String currency = productOffers.get(0).currency();

            int retailerCount = (int) productOffers.stream()
                    .map(ProductOfferResponse::retailer)
                    .filter(this::hasText)
                    .map(this::normalize)
                    .distinct()
                    .count();

            ProductOfferResponse firstOffer = productOffers.get(0);

            comparisons.add(new ProductComparisonResponse(
                            firstOffer.productName(),
                            imageUrl,
                            currency,
                            lowestPrice,
                            highestPrice,
                            retailerCount,
                            List.copyOf(productOffers)
                    )
            );
        }
        return sortComparisons(comparisons, sortOption);
    }

    private List<ProductComparisonResponse> sortComparisons(List<ProductComparisonResponse> comparisons, SortOption sortOption) {
        if (sortOption == null) {
            sortOption = SortOption.PRICE_LOW_TO_HIGH;
        }

        Comparator<ProductComparisonResponse> comparator;

        switch (sortOption) {
            case PRICE_HIGH_TO_LOW:
                comparator = Comparator.comparing(ProductComparisonResponse::highestPrice, Comparator.nullsLast(Comparator.reverseOrder()));
                break;

            case DISCOUNT_HIGH_TO_LOW:
                comparator = Comparator.comparing(this::calculateMaximumDiscount, Comparator.nullsLast(Comparator.reverseOrder()));
                break;

            case NEWEST:
                comparator = Comparator.comparing(this::getLatestVerification, Comparator.nullsLast(Comparator.reverseOrder()));
                break;

            case PRICE_LOW_TO_HIGH:
            default:
                comparator = Comparator.comparing(ProductComparisonResponse::lowestPrice, Comparator.nullsLast(Comparator.naturalOrder()));
                break;
        }

        return comparisons.stream()
                .sorted(comparator)
                .toList();
    }

    private BigDecimal calculateMaximumDiscount(ProductComparisonResponse comparison) {

        return comparison.offers().stream()
                .map(this::calculateDiscount)
                .filter(Objects::nonNull)
                .max(BigDecimal::compareTo)
                .orElse(null);
    }

    private Instant getLatestVerification(ProductComparisonResponse comparison) {

        return comparison.offers().stream()
                .map(ProductOfferResponse::lastVerifiedAt)
                .filter(Objects::nonNull)
                .max(Instant::compareTo)
                .orElse(null);
    }

    private BigDecimal calculateDiscount(ProductOfferResponse offer) {
        if (offer.mrp() == null || offer.price() == null) {
            return null;
        }

        return offer.mrp().subtract(offer.price());
    }

    private String normalize(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
