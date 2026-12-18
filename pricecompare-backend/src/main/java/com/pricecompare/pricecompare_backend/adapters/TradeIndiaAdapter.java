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
import com.pricecompare.pricecompare_backend.service.SupplierProcurementUtils;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * TradeIndia B2B adapter supporting individual supplier card extraction.
 */
@Component
public class TradeIndiaAdapter extends AbstractMarketplaceAdapter {

    private static final Pattern SELLER_CARD_PATTERN = Pattern.compile(
            "(?is)<(?:div|li|article)[^>]+class=[\"'][^\"']*(?:product-card|supplier-card|seller-card|listing-card)[^\"']*[\"'][^>]*>(.*?)</(?:div|li|article)>"
    );
    private static final Pattern COMPANY_PATTERN = Pattern.compile(
            "(?is)class=[\"'][^\"']*(?:company-name|seller-name|supplier-name)[^\"']*[\"'][^>]*>(.*?)</"
    );
    private static final Pattern LOCATION_PATTERN = Pattern.compile(
            "(?is)class=[\"'][^\"']*(?:city|location|address)[^\"']*[\"'][^>]*>(.*?)</"
    );
    private static final Pattern PRODUCT_TITLE_PATTERN = Pattern.compile(
            "(?is)class=[\"'][^\"']*product-title[^\"']*[\"'][^>]*>(.*?)</"
    );

    public TradeIndiaAdapter(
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
        return "TradeIndia";
    }

    @Override
    public boolean isEnabled() {
        return properties == null || properties.getTradeindia().isEnabled();
    }

    @Override
    protected Set<String> getSupportedDomains() {
        return Set.of("tradeindia.com");
    }

    @Override
    protected String buildSearchUrl(String encodedQuery, int page) {
        return page <= 1
                ? "https://www.tradeindia.com/search.html?keyword=" + encodedQuery
                : "https://www.tradeindia.com/search.html?keyword=" + encodedQuery + "&page=" + page;
    }

    @Override
    protected boolean isProductListingUrl(String url) {
        String lower = url.toLowerCase();
        return lower.contains("/products/") && !lower.contains("/manufacturers/");
    }

    @Override
    protected List<String> getPermittedEntryUrls(DiscoveryRequest request) {
        return List.of("https://www.tradeindia.com/manufacturers/");
    }

    @Override
    protected List<ProviderProduct> extractSiteSpecificOffers(String html, String pageUrl, DiscoveryRequest request) {
        List<ProviderProduct> offers = new ArrayList<>();

        // 1. Check __NEXT_DATA__ embedded JSON for individual suppliers
        Map<String, String> pageSpecs = htmlParser.extractSpecifications(html);
        for (JsonNode nextRoot : htmlParser.extractNextDataNodes(html)) {
            collectNextDataSuppliers(nextRoot, pageUrl, pageSpecs, offers);
        }
        if (!offers.isEmpty()) {
            return offers;
        }

        // 2. Fallback to HTML supplier cards
        String pageTitle = htmlParser.extractTitle(html);
        Matcher cardMatcher = SELLER_CARD_PATTERN.matcher(html);
        while (cardMatcher.find()) {
            String block = cardMatcher.group(1);
            String title = null;
            String listingUrl = pageUrl;
            for (HtmlDocumentParser.AnchorLink link : htmlParser.extractAnchors(block, pageUrl)) {
                if (link.url().contains("/products/") && !link.text().isBlank()) {
                    listingUrl = link.url();
                    title = link.text();
                    break;
                }
            }
            if (title == null || title.isBlank()) {
                Matcher pt = PRODUCT_TITLE_PATTERN.matcher(block);
                if (pt.find()) {
                    title = HtmlDocumentParser.stripTags(pt.group(1));
                }
            }
            if (title == null || title.isBlank()) {
                title = pageTitle;
            }
            if (title == null || title.isBlank()) continue;

            Matcher comp = COMPANY_PATTERN.matcher(block);
            String companyName = comp.find() ? HtmlDocumentParser.stripTags(comp.group(1)) : null;
            String retailer = (companyName != null && !companyName.isBlank())
                    ? "TradeIndia - " + companyName
                    : "TradeIndia";

            Matcher loc = LOCATION_PATTERN.matcher(block);
            String location = loc.find() ? HtmlDocumentParser.stripTags(loc.group(1)) : null;

            String plain = HtmlDocumentParser.stripTags(block);
            BigDecimal price = htmlParser.extractMetaOrVisiblePrice(block);
            Integer moq = SupplierProcurementUtils.extractMinimumOrderQty(plain, title, null);

            Map<String, String> specs = new LinkedHashMap<>();
            if (companyName != null && !companyName.isBlank()) specs.put("Seller", companyName);
            if (location != null && !location.isBlank()) specs.put("Seller Location", location);
            if (moq != null) specs.put("MOQ", moq + " units");

            offers.add(new ProviderProduct(
                    title,
                    retailer,
                    "tradeindia.com",
                    null,
                    price,
                    null,
                    "INR",
                    listingUrl,
                    null,
                    location,
                    "TradeIndia",
                    OfferAvailability.IN_STOCK,
                    plain,
                    moq != null ? "MOQ: " + moq : null,
                    Map.copyOf(specs)
            ));
        }
        return offers;
    }

    private void collectNextDataSuppliers(
            JsonNode node,
            String pageUrl,
            Map<String, String> pageSpecs,
            List<ProviderProduct> out
    ) {
        if (node == null || node.isNull()) return;
        if (node.isArray()) {
            for (JsonNode item : node) collectNextDataSuppliers(item, pageUrl, pageSpecs, out);
            return;
        }
        if (!node.isObject()) return;

        String company = firstText(node, "company_name", "companyName", "seller_name", "sellerName", "supplier_name", "supplierName");
        String title = firstText(node, "product_name", "productName", "itemName", "title", "name");
        if (!company.isEmpty() && !title.isEmpty()) {
            String city = firstText(node, "city", "seller_city", "location");
            String state = firstText(node, "state", "seller_state");
            String location = (!city.isEmpty() && !state.isEmpty()) ? city + ", " + state : (!city.isEmpty() ? city : state);
            String profileUrl = firstText(node, "company_url", "companyUrl", "profile_url", "profileUrl", "seller_url");
            String moq = firstText(node, "moq", "min_order_qty", "minOrderQty", "minimum_order_quantity");
            String listingUrl = firstText(node, "product_url", "productUrl", "url", "desktopLink");
            if (listingUrl.isEmpty()) {
                listingUrl = pageUrl;
            } else if (listingUrl.startsWith("/")) {
                listingUrl = "https://www.tradeindia.com" + listingUrl;
            }
            BigDecimal price = HtmlDocumentParser.parsePositivePrice(firstText(node, "price", "selling_price", "min_price", "amount"));

            Map<String, String> specs = new LinkedHashMap<>();
            if (pageSpecs != null) specs.putAll(pageSpecs);
            specs.put("Seller", company);
            if (!profileUrl.isEmpty()) specs.put("Seller Profile", profileUrl);
            if (!location.isEmpty()) specs.put("Seller Location", location);
            if (!moq.isEmpty()) specs.put("MOQ", moq);

            out.add(new ProviderProduct(
                    title,
                    "TradeIndia - " + company,
                    "tradeindia.com",
                    null,
                    price,
                    null,
                    "INR",
                    listingUrl,
                    null,
                    location.isEmpty() ? null : location,
                    "TradeIndia",
                    OfferAvailability.IN_STOCK,
                    null,
                    moq.isEmpty() ? null : "MOQ: " + moq,
                    Map.copyOf(specs)
            ));
            return;
        }
        node.properties().forEach(entry -> collectNextDataSuppliers(entry.getValue(), pageUrl, pageSpecs, out));
    }

    private static String firstText(JsonNode node, String... keys) {
        for (String key : keys) {
            if (node.hasNonNull(key)) {
                String v = node.get(key).asText("").trim();
                if (!v.isEmpty()) return v;
            }
        }
        return "";
    }
}
