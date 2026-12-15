package com.pricecompare.pricecompare_backend.integration.provider;

import reactor.core.publisher.Mono;

public interface ShoppingProvider {
    String getProviderName();
    boolean isEnabled();
    Mono<ProviderSearchResult> search(ProviderSearchRequest request);
}
