package com.pricecompare.pricecompare_backend.adapters;

import com.pricecompare.pricecompare_backend.config.VendorAdapterProperties;
import com.pricecompare.pricecompare_backend.discovery.DiscoveredWebsiteStore;
import com.pricecompare.pricecompare_backend.normalization.OfferNormalizer;
import com.pricecompare.pricecompare_backend.scraping.HtmlDocumentParser;
import com.pricecompare.pricecompare_backend.scraping.HttpPageFetcher;
import com.pricecompare.pricecompare_backend.scraping.RobotsTxtService;
import org.springframework.stereotype.Component;

import java.util.Set;

@Component
public class RelianceDigitalAdapter extends AbstractMarketplaceAdapter {

    public RelianceDigitalAdapter(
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
        return "Reliance Digital";
    }

    @Override
    public boolean isEnabled() {
        return properties.getReliancedigital().isEnabled();
    }

    @Override
    protected Set<String> getSupportedDomains() {
        return Set.of("reliancedigital.in", "www.reliancedigital.in");
    }

    @Override
    protected String buildSearchUrl(String encodedQuery, int page) {
        return "https://www.reliancedigital.in/search?q=" + encodedQuery + (page > 1 ? "&page=" + page : "");
    }

    @Override
    protected boolean isProductListingUrl(String url) {
        return url != null && url.toLowerCase().contains("/p/");
    }
}
