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
public class VijaySalesAdapter extends AbstractMarketplaceAdapter {

    public VijaySalesAdapter(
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
        return "Vijay Sales";
    }

    @Override
    public boolean isEnabled() {
        return properties.getVijaysales().isEnabled();
    }

    @Override
    protected Set<String> getSupportedDomains() {
        return Set.of("vijaysales.com", "www.vijaysales.com");
    }

    @Override
    protected String buildSearchUrl(String encodedQuery, int page) {
        return "https://www.vijaysales.com/search-listing?q=" + encodedQuery + (page > 1 ? "&page=" + page : "");
    }

    @Override
    protected boolean isProductListingUrl(String url) {
        if (url == null) {
            return false;
        }
        String lower = url.toLowerCase();
        return lower.contains("/p/")
                && !lower.contains("/faqs")
                && !lower.contains("/brands")
                && !lower.contains("/support");
    }
}
