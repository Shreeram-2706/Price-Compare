package com.pricecompare.pricecompare_backend.discovery;

import com.pricecompare.pricecompare_backend.integration.provider.ProviderSearchResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;

import java.util.List;

/**
 * Application-level entry point for vendor discovery workflows.
 */
@Service
public class VendorDiscoveryService {

    private static final Logger log = LoggerFactory.getLogger(VendorDiscoveryService.class);

    private final DiscoveryOrchestrator discoveryOrchestrator;
    private final VendorSourceRegistry sourceRegistry;

    public VendorDiscoveryService(
            DiscoveryOrchestrator discoveryOrchestrator,
            VendorSourceRegistry sourceRegistry
    ) {
        this.discoveryOrchestrator = discoveryOrchestrator;
        this.sourceRegistry = sourceRegistry;
    }

    public Mono<List<DiscoveryResult>> discover(DiscoveryRequest request) {
        log.debug("VendorDiscoveryService received discovery request for query='{}'",
                request != null ? request.query() : null);
        return discoveryOrchestrator.discoverAll(request);
    }

    public Mono<List<ProviderSearchResult>> discoverProviderResults(DiscoveryRequest request) {
        return discoveryOrchestrator.discoverAsProviderResults(request);
    }

    public boolean hasRegisteredSources() {
        return sourceRegistry.hasEnabledAdapters();
    }
}
