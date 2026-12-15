
package com.pricecompare.pricecompare_backend.dto.response;

import com.pricecompare.pricecompare_backend.enums.SearchStatus;

import java.time.Instant;
import java.util.List;

public record SearchResponse(
        Long searchId,
        String query,
        SearchStatus status,
        Integer totalProducts,
        Integer totalOffers,
        List<ProductComparisonResponse> comparisons,
        Instant searchedAt
) {
}
