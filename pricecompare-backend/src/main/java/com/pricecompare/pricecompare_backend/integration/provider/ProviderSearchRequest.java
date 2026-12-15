package com.pricecompare.pricecompare_backend.integration.provider;

public record ProviderSearchRequest(
        String query,
        String location,
        String language,
        String countryCode,
        boolean bulkOrder,
        Integer orderQuantity
) {
    public ProviderSearchRequest(
            String query,
            String location,
            String language,
            String countryCode
    ) {
        this(query, location, language, countryCode, true, 1);
    }
}
