package com.pricecompare.pricecompare_backend.discovery;

import com.pricecompare.pricecompare_backend.integration.provider.ProviderSearchRequest;

import java.util.List;

/**
 * Standardized request passed into the vendor discovery pipeline.
 */
public record DiscoveryRequest(
        String query,
        String countryCode,
        String location,
        String language,
        boolean bulkPriority,
        int orderQuantity,
        List<String> targetUrls
) {
    public DiscoveryRequest(String query) {
        this(query, "in", "India", "English", true, 1, List.of());
    }

    public static DiscoveryRequest fromProviderSearchRequest(ProviderSearchRequest request) {
        if (request == null) {
            return new DiscoveryRequest("");
        }
        return new DiscoveryRequest(
                request.query(),
                request.countryCode() == null || request.countryCode().isBlank() ? "in" : request.countryCode(),
                request.location() == null || request.location().isBlank() ? "India" : request.location(),
                request.language() == null || request.language().isBlank() ? "English" : request.language(),
                request.bulkOrder(),
                Math.max(1, request.orderQuantity()),
                List.of()
        );
    }
}
