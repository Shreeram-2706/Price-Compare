package com.pricecompare.pricecompare_backend.scraping;

import com.pricecompare.pricecompare_backend.integration.provider.ProviderSearchResult;
import com.pricecompare.pricecompare_backend.service.DirectPageEnrichmentService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Foundational generic scraping engine for Phase 1.
 * Currently delegates page enrichment to {@link DirectPageEnrichmentService};
 * will be expanded in Phase 4 for multi-format HTML/JSON/embedded-data extraction.
 */
@Component
public class GenericScrapingEngine {

    private static final Logger log = LoggerFactory.getLogger(GenericScrapingEngine.class);

    private final DirectPageEnrichmentService directPageEnrichmentService;

    public GenericScrapingEngine(DirectPageEnrichmentService directPageEnrichmentService) {
        this.directPageEnrichmentService = directPageEnrichmentService;
    }

    public List<ProviderSearchResult> enrichDiscoveredOffers(List<ProviderSearchResult> results) {
        if (results == null || results.isEmpty()) {
            return List.of();
        }
        log.debug("GenericScrapingEngine enriching {} discovery result batch(es).", results.size());
        return directPageEnrichmentService.enrichResults(results);
    }
}
