package com.pricecompare.pricecompare_backend.adapters;

import com.pricecompare.pricecompare_backend.config.VendorAdapterProperties;
import com.pricecompare.pricecompare_backend.discovery.DiscoveredWebsiteStore;
import com.pricecompare.pricecompare_backend.discovery.DiscoveryRequest;
import com.pricecompare.pricecompare_backend.normalization.OfferNormalizer;
import com.pricecompare.pricecompare_backend.scraping.HtmlDocumentParser;
import com.pricecompare.pricecompare_backend.scraping.HttpPageFetcher;
import com.pricecompare.pricecompare_backend.scraping.RobotsTxtService;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;

/**
 * Moglix industrial & B2B supplies adapter.
 */
@Component
public class MoglixAdapter extends AbstractMarketplaceAdapter {

    public MoglixAdapter(
            HttpPageFetcher pageFetcher,
            HtmlDocumentParser htmlParser,
            RobotsTxtService robotsTxtService,
            OfferNormalizer offerNormalizer,
            DiscoveredWebsiteStore websiteStore,
            VendorAdapterProperties properties
    ) {
        super(pageFetcher, htmlParser, robotsTxtService, offerNormalizer, websiteStore, properties);
    }

    @Override
    public String getSourceName() {
        return "Moglix";
    }

    @Override
    public boolean isEnabled() {
        return properties == null || properties.getMoglix().isEnabled();
    }

    @Override
    protected Set<String> getSupportedDomains() {
        return Set.of("moglix.com");
    }

    @Override
    protected String buildSearchUrl(String encodedQuery, int page) {
        return page <= 1
                ? "https://www.moglix.com/search?controller=search&s=" + encodedQuery
                : "https://www.moglix.com/search?controller=search&s=" + encodedQuery + "&page=" + page;
    }

    @Override
    protected List<String> getPermittedEntryUrls(DiscoveryRequest request) {
        return List.of("https://www.moglix.com/");
    }

    @Override
    protected boolean isProductListingUrl(String url) {
        return url.toLowerCase().contains("/mp/");
    }
}
