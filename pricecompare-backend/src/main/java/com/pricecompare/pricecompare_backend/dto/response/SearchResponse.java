package com.pricecompare.pricecompare_backend.dto.response;

import com.pricecompare.pricecompare_backend.enums.SearchStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public record SearchResponse(
        Long searchId,
        String query,
        SearchStatus status,
        Integer totalProducts,
        Integer totalOffers,
        List<ProductComparisonResponse> comparisons,
        Instant searchedAt,
        String resolvedCategory,
        BigDecimal minPriceFilter,
        BigDecimal maxPriceFilter,
        List<String> targetSpecKeys,
        Integer totalSimilarOffers,
        List<ProductComparisonResponse> similarComparisons,
        String missingRequirementExplanation,
        ProcurementSummaryResponse procurementSummary
) {
    public SearchResponse(
            Long searchId,
            String query,
            SearchStatus status,
            Integer totalProducts,
            Integer totalOffers,
            List<ProductComparisonResponse> comparisons,
            Instant searchedAt
    ) {
        this(searchId, query, status, totalProducts, totalOffers, comparisons, searchedAt, null, null, null, List.of(), 0, List.of(), null, null);
    }

    public SearchResponse(
            Long searchId,
            String query,
            SearchStatus status,
            Integer totalProducts,
            Integer totalOffers,
            List<ProductComparisonResponse> comparisons,
            Instant searchedAt,
            String resolvedCategory,
            BigDecimal minPriceFilter,
            BigDecimal maxPriceFilter,
            List<String> targetSpecKeys
    ) {
        this(searchId, query, status, totalProducts, totalOffers, comparisons, searchedAt, resolvedCategory, minPriceFilter, maxPriceFilter, targetSpecKeys, 0, List.of(), null, null);
    }

    public SearchResponse(
            Long searchId,
            String query,
            SearchStatus status,
            Integer totalProducts,
            Integer totalOffers,
            List<ProductComparisonResponse> comparisons,
            Instant searchedAt,
            String resolvedCategory,
            BigDecimal minPriceFilter,
            BigDecimal maxPriceFilter,
            List<String> targetSpecKeys,
            Integer totalSimilarOffers,
            List<ProductComparisonResponse> similarComparisons
    ) {
        this(searchId, query, status, totalProducts, totalOffers, comparisons, searchedAt, resolvedCategory, minPriceFilter, maxPriceFilter, targetSpecKeys, totalSimilarOffers, similarComparisons, null, null);
    }

    public SearchResponse(
            Long searchId,
            String query,
            SearchStatus status,
            Integer totalProducts,
            Integer totalOffers,
            List<ProductComparisonResponse> comparisons,
            Instant searchedAt,
            String resolvedCategory,
            BigDecimal minPriceFilter,
            BigDecimal maxPriceFilter,
            List<String> targetSpecKeys,
            Integer totalSimilarOffers,
            List<ProductComparisonResponse> similarComparisons,
            String missingRequirementExplanation
    ) {
        this(searchId, query, status, totalProducts, totalOffers, comparisons, searchedAt, resolvedCategory, minPriceFilter, maxPriceFilter, targetSpecKeys, totalSimilarOffers, similarComparisons, missingRequirementExplanation, null);
    }
}
