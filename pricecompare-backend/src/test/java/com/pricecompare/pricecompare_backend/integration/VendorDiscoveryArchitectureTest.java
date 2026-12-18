package com.pricecompare.pricecompare_backend.integration;

import com.pricecompare.pricecompare_backend.adapters.VendorSourceAdapter;
import com.pricecompare.pricecompare_backend.discovery.DiscoveryOrchestrator;
import com.pricecompare.pricecompare_backend.discovery.DiscoveryRequest;
import com.pricecompare.pricecompare_backend.discovery.DiscoveryResult;
import com.pricecompare.pricecompare_backend.discovery.VendorSourceRegistry;
import com.pricecompare.pricecompare_backend.enums.OfferAvailability;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderProduct;
import com.pricecompare.pricecompare_backend.integration.provider.VendorDomainUtils;
import com.pricecompare.pricecompare_backend.normalization.OfferNormalizer;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VendorDiscoveryArchitectureTest {

    @Test
    void discoveryOrchestratorHandlesEmptyRegistryWithoutFabricatingResults() {
        VendorSourceRegistry registry = new VendorSourceRegistry(List.of());
        DiscoveryOrchestrator orchestrator = new DiscoveryOrchestrator(registry, 30, 15);

        List<DiscoveryResult> results = orchestrator.discoverAll(new DiscoveryRequest("A4 Paper")).block();
        assertTrue(results != null && results.isEmpty());
        assertFalse(registry.hasEnabledAdapters());
    }

    @Test
    void vendorSourceRegistryRoutesSupportedUrlsAndRejectsUnsupportedOnes() {
        VendorSourceAdapter mockFlipkart = new VendorSourceAdapter() {
            @Override
            public String getSourceName() {
                return "Flipkart";
            }

            @Override
            public boolean supportsUrl(String url) {
                return url != null && url.contains("flipkart.com");
            }

            @Override
            public Flux<String> discoverListingUrls(DiscoveryRequest request) {
                return Flux.empty();
            }

            @Override
            public Mono<List<ProviderProduct>> extractOffers(String listingUrl, DiscoveryRequest request) {
                return Mono.just(List.of());
            }

            @Override
            public Mono<DiscoveryResult> discoverAndExtract(DiscoveryRequest request) {
                return Mono.just(new DiscoveryResult(
                        "Flipkart",
                        request.query(),
                        List.of(),
                        List.of(),
                        Instant.now(),
                        true,
                        null
                ));
            }
        };

        VendorSourceRegistry registry = new VendorSourceRegistry(List.of(mockFlipkart));
        assertTrue(registry.findAdapterForUrl("https://www.flipkart.com/apple-iphone-16/p/itm123").isPresent());
        assertTrue(registry.findAdapterForUrl("https://www.unknownsite.example/item").isEmpty());
    }

    @Test
    void offerNormalizerFiltersNonVendorUrlsAndNormalizesCurrency() {
        OfferNormalizer normalizer = new OfferNormalizer();
        assertTrue(normalizer.isAcceptableVendorUrl("https://www.croma.com/apple-iphone-16/p/123"));
        assertFalse(normalizer.isAcceptableVendorUrl("https://www.buyhatke.com/apple-iphone-16"));
        assertFalse(normalizer.isAcceptableVendorUrl("https://dir.indiamart.com/impcat/a4-size-paper.html"));

        ProviderProduct normalized = normalizer.normalize(
                new ProviderProduct(
                        "Apple iPhone 16",
                        null,
                        null,
                        "123",
                        new BigDecimal("69900"),
                        null,
                        "₹",
                        "https://www.croma.com/apple-iphone-16/p/123",
                        null,
                        null,
                        "DISCOVERY",
                        OfferAvailability.IN_STOCK,
                        null
                ),
                "in"
        );
        assertEquals("Croma", normalized.merchantName());
        assertEquals("croma.com", normalized.merchantDomain());
        assertEquals("INR", normalized.currency());
    }

    @Test
    void vendorDomainUtilsResolvesExpandedRetailersAndFiltersNonVendors() {
        assertEquals("BigBasket", VendorDomainUtils.resolveIndianRetailerName("bigbasket.com"));
        assertEquals("Tata 1mg", VendorDomainUtils.resolveIndianRetailerName("www.1mg.com".replace("www.", "")));
        assertEquals("Reliance Digital", VendorDomainUtils.resolveIndianRetailerName("shop.reliancedigital.in"));
        assertTrue(VendorDomainUtils.isNonVendorDomain("91mobiles.com"));
        assertTrue(VendorDomainUtils.isNonVendorDomain("buyhatke.com"));
        assertTrue(VendorDomainUtils.isNonVendorDomain("youtube.com"));
        assertFalse(VendorDomainUtils.isNonVendorDomain("croma.com"));
        assertEquals("INR", VendorDomainUtils.normalizeCurrency("₹", "in"));
        assertTrue(VendorDomainUtils.isSearchOrCategoryUrl("https://dir.indiamart.com/impcat/a4-size-paper.html"));
        assertTrue(VendorDomainUtils.isSearchOrCategoryUrl("https://www.tradeindia.com/manufacturers/a4-size-paper.html"));
        assertTrue(VendorDomainUtils.isSearchOrCategoryUrl("https://www.zepto.com/pip/a4-paper/123"));
        assertTrue(VendorDomainUtils.isSearchOrCategoryUrl("https://blinkit.com/cn/a4-paper/cid/123"));
        assertFalse(VendorDomainUtils.isSearchOrCategoryUrl("https://www.zepto.com/pn/jk-easy-copier-a4-70-gsm/pvid/abc"));
        assertFalse(VendorDomainUtils.isSearchOrCategoryUrl("https://www.indiamart.com/proddetail/orient-platinum-a4-copier-paper-2854123.html"));
    }
}
