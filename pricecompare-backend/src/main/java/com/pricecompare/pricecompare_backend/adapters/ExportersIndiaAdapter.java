package com.pricecompare.pricecompare_backend.adapters;

import com.pricecompare.pricecompare_backend.config.VendorAdapterProperties;
import com.pricecompare.pricecompare_backend.discovery.DiscoveredWebsiteStore;
import com.pricecompare.pricecompare_backend.discovery.DiscoveryRequest;
import com.pricecompare.pricecompare_backend.enums.OfferAvailability;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderProduct;
import com.pricecompare.pricecompare_backend.normalization.OfferNormalizer;
import com.pricecompare.pricecompare_backend.scraping.HtmlDocumentParser;
import com.pricecompare.pricecompare_backend.scraping.HttpPageFetcher;
import com.pricecompare.pricecompare_backend.scraping.RobotsTxtService;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * ExportersIndia B2B marketplace adapter.
 */
@Component
public class ExportersIndiaAdapter extends AbstractMarketplaceAdapter {

    private static final Pattern SUPPLIER_NAME_PATTERN = Pattern.compile(
            "(?is)class=[\"'][^\"']*(?:comp|supp|seller|member)[^\"']*[\"'][^>]*>(.*?)</"
    );

    public ExportersIndiaAdapter(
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
        return "ExportersIndia";
    }

    @Override
    public boolean isEnabled() {
        return properties == null || properties.getExportersindia().isEnabled();
    }

    @Override
    protected Set<String> getSupportedDomains() {
        return Set.of("exportersindia.com");
    }

    @Override
    protected String buildSearchUrl(String encodedQuery, int page) {
        return page <= 1
                ? "https://www.exportersindia.com/search.php?srch_catg_ty=prod&term=" + encodedQuery
                : "https://www.exportersindia.com/search.php?srch_catg_ty=prod&term=" + encodedQuery + "&page=" + page;
    }

    @Override
    protected List<String> getPermittedEntryUrls(DiscoveryRequest request) {
        return List.of("https://www.exportersindia.com/indian-manufacturers/", "https://www.exportersindia.com/");
    }

    @Override
    protected List<ProviderProduct> extractSiteSpecificOffers(String html, String pageUrl, DiscoveryRequest request) {
        List<ProviderProduct> offers = new ArrayList<>();
        if (html == null || html.isBlank()) return offers;
        String pageTitle = htmlParser.extractTitle(html);
        if (pageTitle == null || pageTitle.isBlank()) return offers;

        Matcher m = SUPPLIER_NAME_PATTERN.matcher(html);
        Set<String> seenSellers = new java.util.LinkedHashSet<>();
        while (m.find() && offers.size() < 10) {
            String seller = HtmlDocumentParser.stripTags(m.group(1)).replaceAll("\\s+", " ").trim();
            if (seller.length() < 3 || seller.length() > 80 || !seenSellers.add(seller.toLowerCase())) {
                continue;
            }
            int end = Math.min(html.length(), m.end() + 900);
            String snippet = html.substring(m.start(), end);
            BigDecimal price = htmlParser.extractMetaOrVisiblePrice(snippet);
            Map<String, String> specs = new LinkedHashMap<>();
            specs.put("Seller", seller);
            offers.add(new ProviderProduct(
                    pageTitle,
                    "ExportersIndia - " + seller,
                    "exportersindia.com",
                    null,
                    price,
                    null,
                    "INR",
                    pageUrl,
                    null,
                    null,
                    "ExportersIndia",
                    OfferAvailability.UNKNOWN,
                    null,
                    null,
                    Map.copyOf(specs)
            ));
        }
        return offers;
    }

    @Override
    protected boolean isProductListingUrl(String url) {
        String lower = url.toLowerCase();
        return lower.contains("/product-detail/") || lower.endsWith(".htm");
    }
}
