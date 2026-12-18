package com.pricecompare.pricecompare_backend.discovery;

import com.pricecompare.pricecompare_backend.adapters.VendorSourceAdapter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/**
 * Central registry of {@link VendorSourceAdapter} implementations.
 * Automatically discovers all Spring-managed adapter beans.
 */
@Component
public class VendorSourceRegistry {

    private static final Logger log = LoggerFactory.getLogger(VendorSourceRegistry.class);

    private final List<VendorSourceAdapter> adapters;

    public VendorSourceRegistry(List<VendorSourceAdapter> adapters) {
        this.adapters = adapters == null ? List.of() : List.copyOf(adapters);
        log.info("Initialized VendorSourceRegistry with {} adapter(s).", this.adapters.size());
    }

    public List<VendorSourceAdapter> getAllAdapters() {
        return adapters;
    }

    public List<VendorSourceAdapter> getEnabledAdapters() {
        return adapters.stream()
                .filter(VendorSourceAdapter::isEnabled)
                .toList();
    }

    public boolean hasEnabledAdapters() {
        return adapters.stream().anyMatch(VendorSourceAdapter::isEnabled);
    }

    public Optional<VendorSourceAdapter> findAdapterForUrl(String url) {
        if (url == null || url.isBlank()) {
            log.debug("Unsupported website source: empty URL.");
            return Optional.empty();
        }
        Optional<VendorSourceAdapter> match = getEnabledAdapters().stream()
                .filter(adapter -> adapter.supportsUrl(url))
                .findFirst();
        if (match.isEmpty()) {
            log.debug("Unsupported website source for URL: {}", url);
        }
        return match;
    }
}
