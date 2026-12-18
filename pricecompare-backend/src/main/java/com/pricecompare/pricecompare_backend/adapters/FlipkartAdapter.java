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
public class FlipkartAdapter extends AbstractMarketplaceAdapter {

    private static final Pattern SELLER_DIV_PATTERN = Pattern.compile(
            "(?is)id=[\"']sellerName[\"'][^>]*>(.*?)</div>"
    );
    private static final Pattern SELLER_JSON_PATTERN = Pattern.compile(
            "(?is)\"sellerName\"\\s*:\\s*\"([^\"]{2,100})\""
    );
    private static final Pattern SOLD_BY_PATTERN = Pattern.compile(
            "(?is)Sold\\s+by\\s*[:\\-]?\\s*<[^>]*>([^<]{2,80})<"
    );

    public FlipkartAdapter(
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
        return "Flipkart";
    }

    @Override
    public boolean isEnabled() {
        return properties.getFlipkart().isEnabled();
    }

    @Override
    protected Set<String> getSupportedDomains() {
        return Set.of("flipkart.com", "www.flipkart.com");
    }

    @Override
    protected String buildSearchUrl(String encodedQuery, int page) {
        return "https://www.flipkart.com/search?q=" + encodedQuery + (page > 1 ? "&page=" + page : "");
    }

    @Override
    protected boolean isProductListingUrl(String url) {
        return url != null && url.toLowerCase().contains("/p/");
    }

    @Override
    protected List<ProviderProduct> extractSiteSpecificOffers(String html, String pageUrl, DiscoveryRequest request) {
        String actualSeller = extractActualFlipkartSeller(html);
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
                    || candidateSeller.equalsIgnoreCase("UNKNOWN")
                    || candidateSeller.equalsIgnoreCase("Flipkart")
                    || candidateSeller.equalsIgnoreCase("Flipkart.com")) {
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

    static String extractActualFlipkartSeller(String html) {
        if (html == null || html.isBlank()) {
            return null;
        }
        Matcher div = SELLER_DIV_PATTERN.matcher(html);
        if (div.find()) {
            String text = HtmlDocumentParser.stripTags(div.group(1)).replaceAll("\\s+", " ").trim();
            if (!text.isEmpty() && !text.toLowerCase(Locale.ROOT).equals("flipkart")) {
                return text;
            }
        }
        Matcher json = SELLER_JSON_PATTERN.matcher(html);
        if (json.find()) {
            String text = json.group(1).trim();
            if (!text.isEmpty() && !text.toLowerCase(Locale.ROOT).equals("flipkart")) {
                return text;
            }
        }
        Matcher soldBy = SOLD_BY_PATTERN.matcher(html);
        if (soldBy.find()) {
            String text = HtmlDocumentParser.stripTags(soldBy.group(1)).trim();
            if (!text.isEmpty() && !text.toLowerCase(Locale.ROOT).equals("flipkart")) {
                return text;
            }
        }
        return null;
    }
}
