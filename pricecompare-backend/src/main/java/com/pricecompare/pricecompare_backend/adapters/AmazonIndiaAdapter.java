package com.pricecompare.pricecompare_backend.adapters;

import com.pricecompare.pricecompare_backend.config.VendorAdapterProperties;
import com.pricecompare.pricecompare_backend.discovery.DiscoveredWebsiteStore;
import com.pricecompare.pricecompare_backend.discovery.DiscoveryRequest;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderProduct;
import com.pricecompare.pricecompare_backend.normalization.OfferNormalizer;
import com.pricecompare.pricecompare_backend.scraping.HtmlDocumentParser;
import com.pricecompare.pricecompare_backend.scraping.HttpPageFetcher;
import com.pricecompare.pricecompare_backend.scraping.RobotsTxtService;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class AmazonIndiaAdapter extends AbstractMarketplaceAdapter {

    private static final Pattern SELLER_PROFILE_PATTERN = Pattern.compile(
            "(?is)id=[\"']sellerProfileTriggerId[\"'][^>]*>([^<]{2,100})<"
    );
    private static final Pattern SOLD_BY_PATTERN = Pattern.compile(
            "(?is)Sold\\s+by\\s*(?:<[^>]*>\\s*)*([A-Za-z0-9&.,'\\- ]{2,80})<"
    );

    public AmazonIndiaAdapter(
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
        return "Amazon India";
    }

    @Override
    public boolean isEnabled() {
        return properties.getAmazon().isEnabled();
    }

    @Override
    protected Set<String> getSupportedDomains() {
        return Set.of("amazon.in", "www.amazon.in");
    }

    @Override
    protected String buildSearchUrl(String encodedQuery, int page) {
        return "https://www.amazon.in/s?k=" + encodedQuery + (page > 1 ? "&page=" + page : "");
    }

    @Override
    protected boolean isProductListingUrl(String url) {
        if (url == null) {
            return false;
        }
        String lower = url.toLowerCase();
        return lower.contains("/dp/") || lower.contains("/gp/product/");
    }

    @Override
    protected List<ProviderProduct> extractSiteSpecificOffers(String html, String pageUrl, DiscoveryRequest request) {
        String actualSeller = extractAmazonSeller(html);
        Map<String, String> tableSpecs = htmlParser.extractSpecifications(html);
        List<ProviderProduct> jsonLd = htmlParser.extractJsonLdProducts(html, pageUrl, getSourceName());

        List<ProviderProduct> baseOffers = new ArrayList<>();
        if (!jsonLd.isEmpty()) {
            for (ProviderProduct p : jsonLd) {
                baseOffers.add(mergeSpecs(p, tableSpecs));
            }
        } else {
            ProviderProduct generic = buildGenericHtmlProduct(html, pageUrl);
            if (generic != null) {
                baseOffers.add(generic);
            }
        }

        List<ProviderProduct> attributed = new ArrayList<>(baseOffers.size());
        for (ProviderProduct p : baseOffers) {
            String candidateSeller = p.merchantName();
            if (candidateSeller == null
                    || candidateSeller.isBlank()
                    || candidateSeller.equalsIgnoreCase("Amazon")
                    || candidateSeller.equalsIgnoreCase("Amazon India")
                    || candidateSeller.equalsIgnoreCase("Amazon.in")
                    || candidateSeller.equalsIgnoreCase("UNKNOWN")) {
                candidateSeller = (actualSeller != null && !actualSeller.isBlank()) ? actualSeller : "UNKNOWN";
            }
            Map<String, String> specs = new LinkedHashMap<>();
            if (p.specifications() != null) specs.putAll(p.specifications());
            specs.put("Seller", candidateSeller);

            attributed.add(new ProviderProduct(
                    p.productTitle(),
                    candidateSeller,
                    p.merchantDomain(),
                    p.providerProductId(),
                    p.price(),
                    p.originalPrice(),
                    p.currency(),
                    p.productUrl(),
                    p.imageUrl(),
                    p.deliveryInformation(),
                    p.providerName(),
                    p.availability(),
                    p.description(),
                    p.stockNote(),
                    Map.copyOf(specs)
            ));
        }
        return attributed;
    }

    static String extractAmazonSeller(String html) {
        if (html == null || html.isBlank()) {
            return null;
        }
        Matcher profile = SELLER_PROFILE_PATTERN.matcher(html);
        if (profile.find()) {
            String text = HtmlDocumentParser.stripTags(profile.group(1)).trim();
            if (!text.isEmpty() && !text.toLowerCase(Locale.ROOT).startsWith("amazon")) {
                return text;
            }
        }
        Matcher soldBy = SOLD_BY_PATTERN.matcher(html);
        if (soldBy.find()) {
            String text = HtmlDocumentParser.stripTags(soldBy.group(1)).trim();
            if (!text.isEmpty()
                    && !text.toLowerCase(Locale.ROOT).startsWith("amazon")
                    && !text.toLowerCase(Locale.ROOT).contains("fulfilled")) {
                return text;
            }
        }
        return null;
    }
}
