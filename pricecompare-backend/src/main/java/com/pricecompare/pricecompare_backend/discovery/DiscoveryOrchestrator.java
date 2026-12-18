package com.pricecompare.pricecompare_backend.discovery;

import com.pricecompare.pricecompare_backend.adapters.VendorSourceAdapter;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderSearchResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Coordinates reactive vendor discovery and offer extraction across all registered
 * {@link VendorSourceAdapter} beans without relying on external search-engine APIs.
 */
@Service
public class DiscoveryOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(DiscoveryOrchestrator.class);
    private static final int MAX_CACHE_ENTRIES = 200;

    private record CachedDiscoveryEntry(List<DiscoveryResult> results, Instant expiresAt) {}

    private final VendorSourceRegistry sourceRegistry;
    private final WebsiteDiscoveryEngine websiteDiscoveryEngine;
    private final Duration discoveryTimeout;
    private final Duration cacheTtl;
    private final Map<String, CachedDiscoveryEntry> discoveryCache = Collections.synchronizedMap(
            new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, CachedDiscoveryEntry> eldest) {
                    return size() > MAX_CACHE_ENTRIES;
                }
            }
    );

    public DiscoveryOrchestrator(
            VendorSourceRegistry sourceRegistry,
            long timeoutSeconds,
            long cacheTtlMinutes
    ) {
        this(sourceRegistry, null, timeoutSeconds, cacheTtlMinutes);
    }

    @Autowired
    public DiscoveryOrchestrator(
            VendorSourceRegistry sourceRegistry,
            WebsiteDiscoveryEngine websiteDiscoveryEngine,
            @Value("${pricecompare.providers.timeout-seconds:75}") long timeoutSeconds,
            @Value("${pricecompare.providers.cache-ttl-minutes:15}") long cacheTtlMinutes
    ) {
        this.sourceRegistry = sourceRegistry;
        this.websiteDiscoveryEngine = websiteDiscoveryEngine;
        this.discoveryTimeout = Duration.ofSeconds(Math.max(5, timeoutSeconds));
        this.cacheTtl = Duration.ofMinutes(Math.max(0, cacheTtlMinutes));
    }

    public Mono<List<DiscoveryResult>> discoverAll(DiscoveryRequest request) {
        if (request == null || request.query() == null || request.query().isBlank()) {
            return Mono.just(List.of());
        }

        log.info("Discovery request received for query='{}', country='{}'", request.query(), request.countryCode());

        String cacheKey = buildCacheKey(request);
        if (!cacheTtl.isZero() && cacheKey != null) {
            CachedDiscoveryEntry cached = discoveryCache.get(cacheKey);
            if (cached != null) {
                if (Instant.now().isBefore(cached.expiresAt())) {
                    log.info("Discovery cache hit for query '{}'", request.query());
                    return Mono.just(cached.results());
                }
                discoveryCache.remove(cacheKey);
            }
        }

        List<VendorSourceAdapter> enabledAdapters = sourceRegistry.getEnabledAdapters();
        if (enabledAdapters.isEmpty()) {
            log.warn("No discovery adapters registered. Returning empty discovery result set for query '{}'.", request.query());
            return Mono.just(List.of());
        }

        log.info("Running discovery across {} adapter(s): {}",
                enabledAdapters.size(),
                enabledAdapters.stream().map(VendorSourceAdapter::getSourceName).toList());

        Mono<Map<String, List<String>>> discoveredByDomainMono = websiteDiscoveryEngine == null
                ? Mono.just(Map.of())
                : websiteDiscoveryEngine.discoverUrlsByDomain(request)
                        .timeout(Duration.ofSeconds(15))
                        .onErrorResume(error -> {
                            log.warn("WebsiteDiscoveryEngine failed for '{}': {}", request.query(), error.getMessage());
                            return Mono.just(Map.of());
                        });

        return discoveredByDomainMono.flatMap(discoveredByDomain -> {
            DiscoveryRequest enrichedRequest = mergeDiscoveredTargetUrls(request, discoveredByDomain);
            return Flux.fromIterable(enabledAdapters)
                    .flatMap(adapter -> adapter.discoverAndExtract(enrichedRequest)
                            .timeout(discoveryTimeout)
                            .switchIfEmpty(Mono.defer(() -> {
                                log.warn("Discovery adapter '{}' returned an empty result.", adapter.getSourceName());
                                return Mono.just(DiscoveryResult.failure(
                                        adapter.getSourceName(),
                                        request.query(),
                                        "Adapter returned an empty response."
                                ));
                            }))
                            .onErrorResume(error -> {
                                log.error("Discovery execution failed for adapter '{}': {}",
                                        adapter.getSourceName(),
                                        error.getMessage(),
                                        error);
                                return Mono.just(DiscoveryResult.failure(
                                        adapter.getSourceName(),
                                        request.query(),
                                        "Discovery execution failed (" + error.getClass().getSimpleName() + "): " + error.getMessage()
                                ));
                            }))
                    .collectList();
        })
        .doOnSuccess(results -> {
                    long successfulSources = results.stream().filter(DiscoveryResult::successful).count();
                    long totalOffers = results.stream()
                            .filter(DiscoveryResult::successful)
                            .mapToLong(r -> r.offers() == null ? 0 : r.offers().size())
                            .sum();

                    if (!cacheTtl.isZero() && cacheKey != null && successfulSources > 0 && totalOffers > 0) {
                        discoveryCache.put(cacheKey, new CachedDiscoveryEntry(
                                List.copyOf(results),
                                Instant.now().plus(cacheTtl)
                        ));
                    }

                    log.info("Discovery completed for query '{}'. Number of discovered sources: {}, Successful: {}, Total offers: {}",
                            request.query(),
                            results.size(),
                            successfulSources,
                            totalOffers);
                });
    }

    public Mono<List<ProviderSearchResult>> discoverAsProviderResults(DiscoveryRequest request) {
        return discoverAll(request)
                .map(results -> results.stream()
                        .map(DiscoveryResult::toProviderSearchResult)
                        .toList());
    }

    private DiscoveryRequest mergeDiscoveredTargetUrls(
            DiscoveryRequest request,
            Map<String, List<String>> discoveredByDomain
    ) {
        Set<String> mergedUrls = new LinkedHashSet<>();
        if (request.targetUrls() != null) {
            mergedUrls.addAll(request.targetUrls());
        }
        if (discoveredByDomain != null && !discoveredByDomain.isEmpty()) {
            discoveredByDomain.values().forEach(urls -> {
                if (urls != null) {
                    mergedUrls.addAll(urls);
                }
            });
        }
        if (mergedUrls.isEmpty()) {
            return request;
        }
        return new DiscoveryRequest(
                request.query(),
                request.countryCode(),
                request.location(),
                request.language(),
                request.bulkPriority(),
                request.orderQuantity(),
                List.copyOf(mergedUrls)
        );
    }

    private String buildCacheKey(DiscoveryRequest request) {
        if (request == null || request.query() == null || request.query().isBlank()) {
            return null;
        }
        String q = request.query().trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        String country = request.countryCode() == null ? "in" : request.countryCode().trim().toLowerCase(Locale.ROOT);
        return q + "|" + country + "|" + request.bulkPriority();
    }
}
