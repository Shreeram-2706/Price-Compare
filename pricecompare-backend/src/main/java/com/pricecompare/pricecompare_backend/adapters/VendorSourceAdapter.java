package com.pricecompare.pricecompare_backend.adapters;

import com.pricecompare.pricecompare_backend.discovery.DiscoveryRequest;
import com.pricecompare.pricecompare_backend.discovery.DiscoveryResult;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderProduct;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.List;

/**
 * Common contract for website-specific vendor discovery and offer extraction adapters.
 * Future adapters (e.g., FlipkartAdapter, AmazonAdapter, IndiaMartAdapter, TradeIndiaAdapter)
 * implement this interface independently.
 */
public interface VendorSourceAdapter {

    /**
     * Canonical name of the website or marketplace source (e.g., "Flipkart", "IndiaMART").
     */
    String getSourceName();

    /**
     * Whether this adapter is currently enabled for discovery.
     */
    default boolean isEnabled() {
        return true;
    }

    /**
     * Determines whether a candidate URL belongs to the website handled by this adapter.
     */
    boolean supportsUrl(String url);

    /**
     * Discovers relevant product listing URLs on this source for the given request.
     */
    Flux<String> discoverListingUrls(DiscoveryRequest request);

    /**
     * Extracts individual seller/vendor offers from a supported listing URL.
     */
    Mono<List<ProviderProduct>> extractOffers(String listingUrl, DiscoveryRequest request);

    /**
     * Runs discovery and extraction for this source and returns a standardized result.
     */
    Mono<DiscoveryResult> discoverAndExtract(DiscoveryRequest request);
}
