package com.pricecompare.pricecompare_backend.service;

import com.pricecompare.pricecompare_backend.exception.ProviderIntegrationException;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderSearchRequest;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderSearchResult;
import com.pricecompare.pricecompare_backend.integration.provider.ShoppingProvider;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
public class ShoppingProviderOrchestrator {
    private static final Logger log = LoggerFactory.getLogger(ShoppingProviderOrchestrator.class);
    private static final int MAX_CACHE_ENTRIES = 200;

    private record CachedSearchEntry(List<ProviderSearchResult> results, Instant expiresAt) {}

    private final List<ShoppingProvider> providers;
    private final Duration providerTimeout;
    private final Duration cacheTtl;
    private final Map<String, CachedSearchEntry> searchCache = Collections.synchronizedMap(
            new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, CachedSearchEntry> eldest) {
                    return size() > MAX_CACHE_ENTRIES;
                }
            }
    );

    public ShoppingProviderOrchestrator(
            List<ShoppingProvider> providers,
            @Value("${pricecompare.providers.timeout-seconds:25}") long timeoutSeconds,
            @Value("${pricecompare.providers.cache-ttl-minutes:15}") long cacheTtlMinutes
    ) {
        this.providers = providers;
        this.providerTimeout = Duration.ofSeconds(timeoutSeconds);
        this.cacheTtl = Duration.ofMinutes(Math.max(0, cacheTtlMinutes));
    }

    public Mono<List<ProviderSearchResult>> searchAll(ProviderSearchRequest request) {
        String cacheKey = buildCacheKey(request);
        if (!cacheTtl.isZero() && cacheKey != null) {
            CachedSearchEntry cached = searchCache.get(cacheKey);
            if (cached != null) {
                if (Instant.now().isBefore(cached.expiresAt())) {
                    log.info("Provider search cache hit for query '{}' (0 external API calls used)", request.query());
                    return Mono.just(cached.results());
                }
                searchCache.remove(cacheKey);
            }
        }

        List<ShoppingProvider> enabledProviders = providers.stream().filter(ShoppingProvider::isEnabled).toList();
        log.info("Starting shopping search for query: {}", request);

        if (enabledProviders.isEmpty()) {
            log.error("No shopping search providers are enabled.");
            return Mono.error(new ProviderIntegrationException("No shopping search providers are enabled."));
        }

        log.info("Enabled shopping providers: {}", enabledProviders.stream().map(ShoppingProvider::getProviderName).toList());

        return Flux.fromIterable(enabledProviders).flatMap(provider -> {
                    log.info("Calling shopping provider: {}", provider.getProviderName());
                    return provider.search(request)
                            .timeout(providerTimeout)
                            .switchIfEmpty(Mono.defer(() -> {
                                log.warn("Provider '{}' returned an empty response.", provider.getProviderName());
                                return Mono.just(createFailureResult(provider, "Provider returned an empty response."));
                            }))

                            .doOnNext(result -> log.info("Provider '{}' completed. Success: {}, Products: {}",
                                    provider.getProviderName(),
                                    result.successful(),
                                    result.products() == null ? 0 : result.products().size()
                            ))

                            .onErrorResume(error -> {
                                log.error("Shopping provider '{}' failed. Error: {}",
                                        provider.getProviderName(),
                                        error.getMessage(),
                                        error
                                );

                                return Mono.just(createFailureResult(
                                        provider, "Provider request failed ("
                                                + error.getClass().getSimpleName()
                                                + "): "
                                                + error.getMessage()
                                ));
                            });
                })

                .collectList()

                .doOnSuccess(results -> {
                    long successfulCount = results.stream().filter(ProviderSearchResult::successful).count();
                    long totalProducts = results.stream()
                            .filter(ProviderSearchResult::successful)
                            .mapToLong(r -> r.products() == null ? 0 : r.products().size())
                            .sum();

                    if (!cacheTtl.isZero() && cacheKey != null && successfulCount > 0 && totalProducts > 0) {
                        searchCache.put(cacheKey, new CachedSearchEntry(
                                List.copyOf(results),
                                Instant.now().plus(cacheTtl)
                        ));
                    }

                    log.info(
                            "Shopping search completed. Total providers: {}, Successful: {}, Failed: {}",
                            results.size(),
                            successfulCount,
                            results.size() - successfulCount
                    );
                });
    }

    private String buildCacheKey(ProviderSearchRequest request) {
        if (request == null || request.query() == null || request.query().isBlank()) {
            return null;
        }
        String q = request.query().trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        String country = request.countryCode() == null ? "in" : request.countryCode().trim().toLowerCase(Locale.ROOT);
        return q + "|" + country + "|" + request.bulkOrder();
    }

    private ProviderSearchResult createFailureResult(
            ShoppingProvider provider,
            String errorMessage) {

        return new ProviderSearchResult(
                provider.getProviderName(),
                "",
                List.of(),
                Instant.now(),
                false,
                errorMessage
        );
    }
}
