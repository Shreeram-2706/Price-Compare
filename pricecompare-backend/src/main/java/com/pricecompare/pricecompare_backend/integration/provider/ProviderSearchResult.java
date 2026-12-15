package com.pricecompare.pricecompare_backend.integration.provider;

import java.time.Instant;
import java.util.List;

public record ProviderSearchResult(
        String providerName,
        String searchQuery,
        List<ProviderProduct> products,
        Instant retrievedAt,
        boolean successful,
        String errorMessage
) {
}
