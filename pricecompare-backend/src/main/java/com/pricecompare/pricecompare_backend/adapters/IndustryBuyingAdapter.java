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
 * IndustryBuying B2B procurement adapter.
 */
@Component
public class IndustryBuyingAdapter extends AbstractMarketplaceAdapter {

    public IndustryBuyingAdapter(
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
        return "Industrybuying";
    }

    @Override
    public boolean isEnabled() {
        return properties == null || properties.getIndustrybuying().isEnabled();
    }

    @Override
    protected Set<String> getSupportedDomains() {
        return Set.of("industrybuying.com");
    }

    @Override
    protected String buildSearchUrl(String encodedQuery, int page) {
        return page <= 1
                ? "https://www.industrybuying.com/search/?q=" + encodedQuery
                : "https://www.industrybuying.com/search/?q=" + encodedQuery + "&page=" + page;
    }

    @Override
    protected List<String> getPermittedEntryUrls(DiscoveryRequest request) {
        return List.of("https://www.industrybuying.com/");
    }

    @Override
    protected boolean isProductListingUrl(String url) {
        String lower = url.toLowerCase();
        return lower.contains("/p/") || lower.matches(".*/[a-z0-9-]+-[0-9]+/?$");
    }
}
