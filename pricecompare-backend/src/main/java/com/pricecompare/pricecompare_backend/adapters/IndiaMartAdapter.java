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
 * IndiaMART B2B adapter supporting individual seller discovery and extraction
 * (company name, seller profile URL, location, price, MOQ, and specifications).
 */
@Component
public class IndiaMartAdapter extends AbstractMarketplaceAdapter {

    private static final Pattern SELLER_CARD_PATTERN = Pattern.compile(
            "(?is)<(?:div|li|article)[^>]+class=[\"'][^\"']*(?:lst_cl|prd-card|supplier-card|card-item)[^\"']*[\"'][^>]*>(.*?)</(?:div|li|article)>"
    );
    private static final Pattern COMPANY_PATTERN = Pattern.compile(
            "(?is)class=[\"'][^\"']*(?:lcname|company-name|seller-name|cmp-name)[^\"']*[\"'][^>]*>(.*?)</"
    );
    private static final Pattern LOCATION_PATTERN = Pattern.compile(
            "(?is)class=[\"'][^\"']*(?:city|loc|location|address)[^\"']*[\"'][^>]*>(.*?)</"
    );

    public IndiaMartAdapter(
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
        return "IndiaMART";
    }

    @Override
    public boolean isEnabled() {
        return properties == null || properties.getIndiamart().isEnabled();
    }

    @Override
    protected Set<String> getSupportedDomains() {
        return Set.of("indiamart.com");
    }

    @Override
    protected String buildSearchUrl(String encodedQuery, int page) {
        return page <= 1
                ? "https://dir.indiamart.com/search.mp?ss=" + encodedQuery
                : "https://dir.indiamart.com/search.mp?ss=" + encodedQuery + "&page=" + page;
    }

    @Override
    protected List<String> getPermittedEntryUrls(DiscoveryRequest request) {
        return List.of("https://dir.indiamart.com/", "https://www.indiamart.com/");
    }

    @Override
    protected boolean isProductListingUrl(String url) {
        String lower = url.toLowerCase();
        return lower.contains("/proddetail/") || lower.contains("/impcat/");
    }

    @Override
    protected List<ProviderProduct> extractSiteSpecificOffers(String html, String pageUrl, DiscoveryRequest request) {
        List<ProviderProduct> offers = new ArrayList<>();

        // 1. Check __NEXT_DATA__ embedded JSON if present
        Map<String, String> pageSpecs = htmlParser.extractSpecifications(html);
        for (JsonNode nextRoot : htmlParser.extractNextDataNodes(html)) {
            collectNextDataSellers(nextRoot, pageUrl, pageSpecs, offers);
        }
        if (!offers.isEmpty()) {
            return offers;
        }

        // 2. Parse individual seller cards on search/directory HTML
        Matcher cardMatcher = SELLER_CARD_PATTERN.matcher(html);
        while (cardMatcher.find()) {
            String block = cardMatcher.group(1);
            String title = null;
            String listingUrl = pageUrl;
            String sellerProfileUrl = null;

            for (HtmlDocumentParser.AnchorLink link : htmlParser.extractAnchors(block, pageUrl)) {
                if (link.url().contains("/proddetail/") && title == null && !link.text().isBlank()) {
                    listingUrl = link.url();
                    title = link.text();
                } else if (link.url().contains("indiamart.com/") && !link.url().contains("/proddetail/") && sellerProfileUrl == null) {
                    sellerProfileUrl = link.url();
                }
            }
            if (title == null || title.isBlank()) continue;

            Matcher comp = COMPANY_PATTERN.matcher(block);
            String companyName = comp.find() ? HtmlDocumentParser.stripTags(comp.group(1)) : null;
            String retailer = (companyName != null && !companyName.isBlank())
                    ? "IndiaMART - " + companyName
                    : "IndiaMART";

            Matcher loc = LOCATION_PATTERN.matcher(block);
            String location = loc.find() ? HtmlDocumentParser.stripTags(loc.group(1)) : null;

            String plain = HtmlDocumentParser.stripTags(block);
            BigDecimal price = htmlParser.extractMetaOrVisiblePrice(block);
            Integer moq = SupplierProcurementUtils.extractMinimumOrderQty(plain, title, null);

            Map<String, String> specs = new LinkedHashMap<>();
            if (companyName != null && !companyName.isBlank()) specs.put("Seller", companyName);
            if (sellerProfileUrl != null) specs.put("Seller Profile", sellerProfileUrl);
            if (location != null && !location.isBlank()) specs.put("Seller Location", location);
            if (moq != null) specs.put("MOQ", moq + " units");

            offers.add(new ProviderProduct(
                    title,
                    retailer,
                    "indiamart.com",
                    null,
                    price,
                    null,
                    "INR",
                    listingUrl,
                    null,
                    location,
                    "IndiaMART",
                    OfferAvailability.IN_STOCK,
                    plain,
                    moq != null ? "MOQ: " + moq : null,
                    Map.copyOf(specs)
            ));
        }

        if (!offers.isEmpty()) {
            return offers;
        }

        // 3. Parse impcat directory supplier blocks around /proddetail/ links
        return extractImpcatSupplierOffers(html, pageUrl);
    }

    private List<ProviderProduct> extractImpcatSupplierOffers(String html, String pageUrl) {
        List<ProviderProduct> offers = new ArrayList<>();
        if (html == null || html.isBlank()) return offers;

        List<HtmlDocumentParser.AnchorLink> allLinks = htmlParser.extractAnchors(html, pageUrl);
        java.util.Set<String> seenProds = new java.util.LinkedHashSet<>();

        for (int i = 0; i < allLinks.size(); i++) {
            HtmlDocumentParser.AnchorLink link = allLinks.get(i);
            String u = link.url();
            if (u == null || !u.contains("/proddetail/") || link.text() == null || link.text().isBlank()) {
                continue;
            }
            if (!seenProds.add(u)) continue;

            String title = link.text().trim();
            String sellerName = null;
            String sellerProfileUrl = null;

            // Look ahead a few anchors for the paired seller profile link (www.indiamart.com/<company-slug>/)
            for (int j = i + 1; j < Math.min(allLinks.size(), i + 6); j++) {
                HtmlDocumentParser.AnchorLink next = allLinks.get(j);
                String nu = next.url();
                if (nu == null) continue;
                if (nu.contains("/proddetail/")) break;
                if (nu.contains("indiamart.com/")
                        && !nu.contains("/impcat/")
                        && !nu.contains("/city/")
                        && !nu.contains("dir.indiamart.com")
                        && next.text() != null && !next.text().isBlank()
                        && !next.text().equalsIgnoreCase("Contact Supplier")
                        && !next.text().equalsIgnoreCase("Get Best Price")) {
                    sellerProfileUrl = nu;
                    sellerName = next.text().trim();
                    break;
                }
            }

            // Locate nearby HTML snippet around the proddetail URL for price / location / MOQ
            int idx = html.indexOf(u);
            if (idx < 0) {
                String path = u.replaceFirst("^https?://[^/]+", "");
                idx = html.indexOf(path);
            }
            BigDecimal price = null;
            String location = null;
            Integer moq = null;
            if (idx >= 0) {
                int start = Math.max(0, idx - 200);
                int end = Math.min(html.length(), idx + 1500);
                String snippet = html.substring(start, end);
                price = htmlParser.extractMetaOrVisiblePrice(snippet);
                Matcher loc = LOCATION_PATTERN.matcher(snippet);
                if (loc.find()) {
                    location = HtmlDocumentParser.stripTags(loc.group(1));
                }
                moq = SupplierProcurementUtils.extractMinimumOrderQty(HtmlDocumentParser.stripTags(snippet), title, null);
            }

            String finalSeller = (sellerName != null && !sellerName.isBlank()) ? sellerName : "UNKNOWN";
            Map<String, String> specs = new LinkedHashMap<>();
            specs.put("Seller", finalSeller);
            if (sellerProfileUrl != null) specs.put("Seller Profile", sellerProfileUrl);
            if (location != null && !location.isBlank()) specs.put("Seller Location", location);
            if (moq != null) specs.put("MOQ", moq + " units");

            offers.add(new ProviderProduct(
                    title,
                    finalSeller.equals("UNKNOWN") ? "UNKNOWN" : "IndiaMART - " + finalSeller,
                    "indiamart.com",
                    null,
                    price,
                    null,
                    "INR",
                    u,
                    null,
                    location,
                    "IndiaMART",
                    OfferAvailability.UNKNOWN,
                    null,
                    moq != null ? "MOQ: " + moq : null,
                    Map.copyOf(specs)
            ));
            if (offers.size() >= 15) break;
        }
        return offers;
    }

    private void collectNextDataSellers(
            JsonNode node,
            String pageUrl,
            Map<String, String> pageSpecs,
            List<ProviderProduct> out
    ) {
        if (node == null || node.isNull()) return;
        if (node.isArray()) {
            for (JsonNode item : node) collectNextDataSellers(item, pageUrl, pageSpecs, out);
            return;
        }
        if (!node.isObject()) return;

        if (node.has("itemName") && node.has("companyName")) {
            String title = node.path("itemName").asText("").trim();
            String company = node.path("companyName").asText("").trim();
            String city = node.path("city").asText("").trim();
            String state = node.path("state").asText("").trim();
            String location = (!city.isEmpty() && !state.isEmpty()) ? city + ", " + state : (!city.isEmpty() ? city : state);
            String companyUrl = node.path("companyUrl").asText("").trim();
            String moq = node.path("moq").asText("").trim();
            String url = node.path("desktopLink").asText(node.path("itemUrl").asText("")).trim();
            if (url.isEmpty()) {
                url = pageUrl;
            }
            BigDecimal price = HtmlDocumentParser.parsePositivePrice(node.path("price").asText(""));
            if (!title.isEmpty() && url != null && !url.isEmpty()) {
                Map<String, String> specs = new LinkedHashMap<>();
                if (pageSpecs != null) specs.putAll(pageSpecs);
                if (!company.isEmpty()) specs.put("Seller", company);
                if (!companyUrl.isEmpty()) specs.put("Seller Profile", companyUrl);
                if (!location.isEmpty()) specs.put("Seller Location", location);
                if (!moq.isEmpty()) specs.put("MOQ", moq);
                out.add(new ProviderProduct(
                        title,
                        company.isEmpty() ? "IndiaMART" : "IndiaMART - " + company,
                        "indiamart.com",
                        null,
                        price,
                        null,
                        "INR",
                        url,
                        null,
                        location.isEmpty() ? null : location,
                        "IndiaMART",
                        OfferAvailability.IN_STOCK,
                        null,
                        moq.isEmpty() ? null : "MOQ: " + moq,
                        Map.copyOf(specs)
                ));
            }
            return;
        }
        node.properties().forEach(entry -> collectNextDataSellers(entry.getValue(), pageUrl, pageSpecs, out));
    }
}
