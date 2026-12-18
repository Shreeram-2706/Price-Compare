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
 * L&T-SuFin B2B marketplace adapter.
 */
@Component
public class LtSufinAdapter extends AbstractMarketplaceAdapter {

    public LtSufinAdapter(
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
        return "L&T-SuFin";
    }

    @Override
    public boolean isEnabled() {
        return properties == null || properties.getLtsufin().isEnabled();
    }

    @Override
    protected Set<String> getSupportedDomains() {
        return Set.of("lntsufin.com");
    }

    @Override
    protected String buildSearchUrl(String encodedQuery, int page) {
        return "https://www.lntsufin.com/";
    }

    @Override
    protected List<String> getPermittedEntryUrls(DiscoveryRequest request) {
        return List.of("https://www.lntsufin.com/");
    }

    @Override
    protected boolean supportsDirectSearchExtraction() {
        return false;
    }

    @Override
    protected boolean isProductListingUrl(String url) {
        String lower = url.toLowerCase();
        return lower.contains("/product/") || lower.contains("/p/");
    }
}
