package com.pricecompare.pricecompare_backend.discovery;

import com.pricecompare.pricecompare_backend.integration.provider.ProviderProduct;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderSearchResult;

import java.time.Instant;
import java.util.List;

/**
 * Standardized discovery and extraction outcome returned by a {@code VendorSourceAdapter}.
 */
public record DiscoveryResult(
        String sourceName,
        String query,
        List<String> discoveredUrls,
        List<ProviderProduct> offers,
        Instant retrievedAt,
        boolean successful,
        String errorMessage
) {
    public static DiscoveryResult failure(String sourceName, String query, String errorMessage) {
        return new DiscoveryResult(
                sourceName,
                query,
                List.of(),
                List.of(),
                Instant.now(),
                false,
                errorMessage
        );
    }

    public static DiscoveryResult unsupported(String sourceName, String query, String url) {
        return new DiscoveryResult(
                sourceName,
                query,
                List.of(),
                List.of(),
                Instant.now(),
                false,
                "Unsupported website source for URL: " + url
        );
    }

    public ProviderSearchResult toProviderSearchResult() {
        return new ProviderSearchResult(
                sourceName,
                query,
                offers == null ? List.of() : offers,
                retrievedAt != null ? retrievedAt : Instant.now(),
                successful,
                errorMessage
        );
    }
}
