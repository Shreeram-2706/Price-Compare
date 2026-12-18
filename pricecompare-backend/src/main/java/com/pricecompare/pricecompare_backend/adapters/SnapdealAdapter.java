package com.pricecompare.pricecompare_backend.adapters;

import com.pricecompare.pricecompare_backend.config.VendorAdapterProperties;
import com.pricecompare.pricecompare_backend.discovery.DiscoveredWebsiteStore;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderProduct;
import com.pricecompare.pricecompare_backend.normalization.OfferNormalizer;
import com.pricecompare.pricecompare_backend.scraping.HtmlDocumentParser;
import com.pricecompare.pricecompare_backend.scraping.HttpPageFetcher;
import com.pricecompare.pricecompare_backend.scraping.RobotsTxtService;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

@Component
public class SnapdealAdapter extends AbstractMarketplaceAdapter {

    public SnapdealAdapter(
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
        return "Snapdeal";
    }

    @Override
    public boolean isEnabled() {
        return properties.getSnapdeal().isEnabled();
    }

    @Override
    protected Set<String> getSupportedDomains() {
        return Set.of("snapdeal.com", "www.snapdeal.com");
    }

    @Override
    protected String buildSearchUrl(String encodedQuery, int page) {
        return "https://www.snapdeal.com/search?keyword=" + encodedQuery + (page > 1 ? "&page=" + page : "");
    }

    @Override
    protected boolean isProductListingUrl(String url) {
        return url != null && url.toLowerCase().contains("/product/");
    }

    @Override
    protected List<ProviderProduct> deduplicateOffers(List<ProviderProduct> offers) {
        if (offers == null || offers.isEmpty()) {
            return List.of();
        }
        Map<String, ProviderProduct> deduped = new LinkedHashMap<>();
        for (ProviderProduct offer : offers) {
            String canonicalSeller = canonicalizeSellerKey(offer.merchantName());
            String normalizedTitle = offer.productTitle() == null ? "" : offer.productTitle().toLowerCase(Locale.ROOT)
                    .replaceAll("[^a-z0-9]+", " ").trim();
            String priceKey = offer.price() != null ? offer.price().stripTrailingZeros().toPlainString() : "na";
            String key = canonicalSeller + "|" + normalizedTitle + "|" + priceKey;
            deduped.putIfAbsent(key, offer);
        }
        return List.copyOf(deduped.values());
    }

    static String canonicalizeSellerKey(String sellerName) {
        if (sellerName == null || sellerName.isBlank()) {
            return "unknown";
        }
        String cleaned = sellerName.toLowerCase(Locale.ROOT)
                .replaceAll("\\b(private|pvt|limited|ltd|llp|inc|corp|company|co|global|enterprises|traders|mart)\\b", " ")
                .replaceAll("[^a-z0-9]+", "");
        return cleaned.isBlank() ? sellerName.toLowerCase(Locale.ROOT).trim() : cleaned;
    }
}
