
package com.pricecompare.pricecompare_backend.service;

import com.pricecompare.pricecompare_backend.dto.request.SearchRequest;
import com.pricecompare.pricecompare_backend.dto.response.ProductComparisonResponse;
import com.pricecompare.pricecompare_backend.dto.response.ProductOfferResponse;
import com.pricecompare.pricecompare_backend.dto.response.SearchResponse;
import com.pricecompare.pricecompare_backend.entity.SearchExecution;
import com.pricecompare.pricecompare_backend.enums.SearchStatus;
import com.pricecompare.pricecompare_backend.enums.SortOption;
import com.pricecompare.pricecompare_backend.exception.ProviderIntegrationException;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderSearchRequest;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderSearchResult;
import com.pricecompare.pricecompare_backend.repository.SearchExecutionRepository;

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

    private final SearchExecutionRepository searchRepository;
    private final ShoppingProviderOrchestrator providerOrchestrator;
    private final SearchResultPersistenceService persistenceService;
    private final SearchRelevanceService searchRelevanceService;
    private final DirectPageEnrichmentService directPageEnrichmentService;
    private final QueryCleaningService queryCleaningService;

    public SearchService(
            SearchExecutionRepository searchRepository,
            ShoppingProviderOrchestrator providerOrchestrator,
            SearchResultPersistenceService persistenceService,
            SearchRelevanceService searchRelevanceService,
            DirectPageEnrichmentService directPageEnrichmentService,
            QueryCleaningService queryCleaningService
    ) {
        this.searchRepository = searchRepository;
        this.providerOrchestrator = providerOrchestrator;
        this.persistenceService = persistenceService;
        this.searchRelevanceService = searchRelevanceService;
        this.directPageEnrichmentService = directPageEnrichmentService;
        this.queryCleaningService = queryCleaningService;
    }

    public SearchResponse search(SearchRequest request) {

        String query = request.query().trim();
        String cleanedQuery = queryCleaningService.cleanForSearch(query);

        SearchExecution execution = new SearchExecution();

        execution.setQuery(query);
        execution.setStatus(SearchStatus.IN_PROGRESS);
        execution.setStartedAt(Instant.now());

        execution = searchRepository.save(execution);

        try {

            boolean bulkPriority = request.isBulkPriority();

            ProviderSearchRequest providerRequest =
                    new ProviderSearchRequest(
                            cleanedQuery,
                            "India",
                            "English",
                            "in",
                            bulkPriority,
                            request.resolvedOrderQuantity()
                    );

            List<ProviderSearchResult> providerResults =
                    providerOrchestrator.searchAll(providerRequest)
                            .block(Duration.ofSeconds(35));

            if (providerResults == null) {
                throw new ProviderIntegrationException(
                        "Shopping providers returned no response."
                );
            }

            // STEP 1: Filter irrelevant products before database persistence.
            List<ProviderSearchResult> relevantResults =
                    searchRelevanceService.filterRelevantResults(
                            cleanedQuery,
                            providerResults
                    );

            // STEP 1.5: Enrich direct retailer URLs with verified stock availability (pure Java).
            List<ProviderSearchResult> enrichedResults =
                    directPageEnrichmentService.enrichResults(relevantResults);

            // STEP 2: Persist only relevant provider results.
            List<ProductOfferResponse> offers =
                    persistenceService.persistResults(
                            execution.getId(),
                            enrichedResults
                    );

            // STEP 3: Filter extreme low-price outliers (e.g. mislabeled accessories), sort, & cap per-retailer spam.
            List<ProductOfferResponse> sanitizedOffers =
                    filterPriceOutliers(offers);

            List<ProductOfferResponse> sortedOffers =
                    capOffersPerRetailer(
                            sortOffers(sanitizedOffers, request.sortBy()),
                            3,
                            6
                    );

            // STEP 4: Group offers by product.
            List<ProductComparisonResponse> comparisons =
                    groupOffersByProduct(sortedOffers, request.sortBy());

            SearchExecution completedExecution =
                    searchRepository.findById(execution.getId())
                            .orElseThrow(() -> new IllegalStateException(
                                    "Search execution could not be found."
                            ));

            return new SearchResponse(
                    completedExecution.getId(),
                    query,
                    completedExecution.getStatus(),
                    comparisons.size(),
                    sortedOffers.size(),
                    comparisons,
                    completedExecution.getCreatedAt()
            );

        } catch (RuntimeException exception) {

            execution.setStatus(SearchStatus.FAILED);
            execution.setCompletedAt(Instant.now());

            searchRepository.save(execution);

            throw exception;
        }
    }

    /**
     * Removes extreme low-price outliers (e.g. an ₹89 phone case mislabeled as a ₹12,000 phone)
     * when the result set has a clear higher-price consensus.
     */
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

        return offers.stream()
                .filter(offer -> offer.price() == null
                        || offer.price().compareTo(minAllowedPrice) >= 0)
                .toList();
    }

    private List<ProductOfferResponse> capOffersPerRetailer(
            List<ProductOfferResponse> offers,
            int maxRetailOffers,
            int maxSupplierOffers
    ) {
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

    private List<ProductOfferResponse> sortOffers(
            List<ProductOfferResponse> offers,
            SortOption sortOption
    ) {

        Comparator<ProductOfferResponse> comparator;

        if (sortOption == null) {
            sortOption = SortOption.PRICE_LOW_TO_HIGH;
        }

        switch (sortOption) {

            case PRICE_HIGH_TO_LOW:

                comparator = Comparator.comparing(
                        ProductOfferResponse::price,
                        Comparator.nullsLast(Comparator.reverseOrder())
                );
                break;

            case DISCOUNT_HIGH_TO_LOW:

                comparator = Comparator.comparing(
                        this::calculateDiscount,
                        Comparator.nullsLast(Comparator.reverseOrder())
                );
                break;

            case NEWEST:

                comparator = Comparator.comparing(
                        ProductOfferResponse::lastVerifiedAt,
                        Comparator.nullsLast(Comparator.reverseOrder())
                );
                break;

            case PRICE_LOW_TO_HIGH:
            default:

                comparator = Comparator.comparing(
                        ProductOfferResponse::price,
                        Comparator.nullsLast(Comparator.naturalOrder())
                );
                break;
        }

        return offers.stream()
                .sorted(comparator)
                .toList();
    }

    private List<ProductComparisonResponse> groupOffersByProduct(
            List<ProductOfferResponse> offers,
            SortOption sortOption
    ) {

        Map<String, List<ProductOfferResponse>> groupedOffers =
                new LinkedHashMap<>();

        for (ProductOfferResponse offer : offers) {

            String key = normalize(offer.productName())
                    + "|" + normalize(offer.currency());

            groupedOffers.computeIfAbsent(
                    key,
                    ignored -> new ArrayList<>()
            ).add(offer);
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

            comparisons.add(
                    new ProductComparisonResponse(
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

    private List<ProductComparisonResponse> sortComparisons(
            List<ProductComparisonResponse> comparisons,
            SortOption sortOption
    ) {

        if (sortOption == null) {
            sortOption = SortOption.PRICE_LOW_TO_HIGH;
        }

        Comparator<ProductComparisonResponse> comparator;

        switch (sortOption) {

            case PRICE_HIGH_TO_LOW:

                comparator = Comparator.comparing(
                        ProductComparisonResponse::highestPrice,
                        Comparator.nullsLast(Comparator.reverseOrder())
                );
                break;

            case DISCOUNT_HIGH_TO_LOW:

                comparator = Comparator.comparing(
                        this::calculateMaximumDiscount,
                        Comparator.nullsLast(Comparator.reverseOrder())
                );
                break;

            case NEWEST:

                comparator = Comparator.comparing(
                        this::getLatestVerification,
                        Comparator.nullsLast(Comparator.reverseOrder())
                );
                break;

            case PRICE_LOW_TO_HIGH:
            default:

                comparator = Comparator.comparing(
                        ProductComparisonResponse::lowestPrice,
                        Comparator.nullsLast(Comparator.naturalOrder())
                );
                break;
        }

        return comparisons.stream()
                .sorted(comparator)
                .toList();
    }

    private BigDecimal calculateMaximumDiscount(
            ProductComparisonResponse comparison
    ) {

        return comparison.offers().stream()
                .map(this::calculateDiscount)
                .filter(Objects::nonNull)
                .max(BigDecimal::compareTo)
                .orElse(null);
    }

    private Instant getLatestVerification(
            ProductComparisonResponse comparison
    ) {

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

        return value == null
                ? ""
                : value.trim().toLowerCase(Locale.ROOT);
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
