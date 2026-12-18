package com.pricecompare.pricecompare_backend.scraping;

import com.pricecompare.pricecompare_backend.enums.OfferAvailability;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderProduct;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderUrlUtils;
import com.pricecompare.pricecompare_backend.integration.provider.VendorDomainUtils;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reusable HTML, JSON-LD, embedded JSON, meta tag, specification table,
 * and pagination extraction utilities for Phase 2 website adapters.
 */
@Component
public class HtmlDocumentParser {

    private static final Pattern JSON_LD_PATTERN = Pattern.compile(
            "<script[^>]+type=[\"']application/ld\\+json[\"'][^>]*>(.*?)</script>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );
    private static final Pattern NEXT_DATA_PATTERN = Pattern.compile(
            "<script[^>]+id=[\"']__NEXT_DATA__[\"'][^>]*>(.*?)</script>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );
    private static final Pattern META_TAG_PATTERN = Pattern.compile(
            "<meta\\s+([^>]+)>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );
    private static final Pattern TITLE_TAG_PATTERN = Pattern.compile(
            "<title[^>]*>(.*?)</title>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );
    private static final Pattern H1_TAG_PATTERN = Pattern.compile(
            "<h1[^>]*>(.*?)</h1>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );
    private static final Pattern ANCHOR_PATTERN = Pattern.compile(
            "<a\\s+[^>]*href=[\"']([^\"'#]+)[\"'][^>]*>(.*?)</a>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );
    private static final Pattern LINK_NEXT_PATTERN = Pattern.compile(
            "<link[^>]+rel=[\"']next[\"'][^>]+href=[\"']([^\"']+)[\"']|<a[^>]+rel=[\"']next[\"'][^>]+href=[\"']([^\"']+)[\"']",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );
    private static final Pattern TABLE_ROW_PATTERN = Pattern.compile(
            "<tr[^>]*>\\s*<t[hd][^>]*>(.*?)</t[hd]>\\s*<td[^>]*>(.*?)</td>\\s*</tr>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );
    private static final Pattern DL_PAIR_PATTERN = Pattern.compile(
            "<dt[^>]*>(.*?)</dt>\\s*<dd[^>]*>(.*?)</dd>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );
    private static final Pattern INR_PRICE_PATTERN = Pattern.compile(
            "(?:₹|Rs\\.?|INR)\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)",
            Pattern.CASE_INSENSITIVE
    );

    private final ObjectMapper objectMapper;

    public HtmlDocumentParser(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public record AnchorLink(String url, String text) {}

    public String extractTitle(String html) {
        Map<String, String> meta = extractMetaTags(html);
        String ogTitle = meta.get("og:title");
        if (hasText(ogTitle)) return ogTitle;
        Matcher h1 = H1_TAG_PATTERN.matcher(html);
        if (h1.find()) {
            String t = stripTags(h1.group(1));
            if (hasText(t)) return t;
        }
        Matcher title = TITLE_TAG_PATTERN.matcher(html);
        return title.find() ? stripTags(title.group(1)) : null;
    }

    public String extractDescription(String html) {
        Map<String, String> meta = extractMetaTags(html);
        String desc = meta.get("og:description");
        if (!hasText(desc)) desc = meta.get("description");
        return hasText(desc) ? desc : null;
    }

    public String extractImageUrl(String html) {
        Map<String, String> meta = extractMetaTags(html);
        String img = meta.get("og:image");
        return hasText(img) ? img : null;
    }

    public BigDecimal extractMetaOrVisiblePrice(String html) {
        Map<String, String> meta = extractMetaTags(html);
        String metaPrice = meta.get("product:price:amount");
        if (!hasText(metaPrice)) metaPrice = meta.get("og:price:amount");
        if (hasText(metaPrice)) {
            BigDecimal parsed = parsePositivePrice(metaPrice);
            if (parsed != null) return parsed;
        }
        Matcher m = INR_PRICE_PATTERN.matcher(stripTags(html));
        if (m.find()) {
            return parsePositivePrice(m.group(1));
        }
        return null;
    }

    public OfferAvailability extractAvailability(String html) {
        Map<String, String> meta = extractMetaTags(html);
        String metaAvail = meta.get("product:availability");
        if (hasText(metaAvail)) {
            String lower = metaAvail.toLowerCase(Locale.ROOT);
            if (lower.contains("out of stock") || lower.contains("oos")) return OfferAvailability.OUT_OF_STOCK;
            if (lower.contains("in stock") || lower.contains("instock")) return OfferAvailability.IN_STOCK;
        }
        String text = stripTags(html).toLowerCase(Locale.ROOT);
        if (text.contains("currently unavailable") || text.contains("out of stock")) {
            return OfferAvailability.OUT_OF_STOCK;
        }
        if (text.contains("in stock") || text.contains("add to cart") || text.contains("buy now")) {
            return OfferAvailability.IN_STOCK;
        }
        return OfferAvailability.UNKNOWN;
    }

    public Map<String, String> extractSpecifications(String html) {
        Map<String, String> specs = new LinkedHashMap<>();
        if (!hasText(html)) return specs;

        Matcher table = TABLE_ROW_PATTERN.matcher(html);
        while (table.find() && specs.size() < 20) {
            String k = stripTags(table.group(1));
            String v = stripTags(table.group(2));
            if (isValidSpecPair(k, v)) {
                specs.putIfAbsent(k, v);
            }
        }

        Matcher dl = DL_PAIR_PATTERN.matcher(html);
        while (dl.find() && specs.size() < 20) {
            String k = stripTags(dl.group(1));
            String v = stripTags(dl.group(2));
            if (isValidSpecPair(k, v)) {
                specs.putIfAbsent(k, v);
            }
        }

        return specs;
    }

    public List<AnchorLink> extractAnchors(String html, String baseUrl) {
        List<AnchorLink> links = new ArrayList<>();
        if (!hasText(html)) return links;
        Matcher m = ANCHOR_PATTERN.matcher(html);
        while (m.find()) {
            String resolved = resolveUrl(baseUrl, m.group(1).trim());
            if (resolved != null) {
                links.add(new AnchorLink(resolved, stripTags(m.group(2))));
            }
        }
        return links;
    }

    public String extractNextPageUrl(String html, String currentUrl) {
        if (!hasText(html)) return null;
        Matcher relNext = LINK_NEXT_PATTERN.matcher(html);
        if (relNext.find()) {
            String href = hasText(relNext.group(1)) ? relNext.group(1) : relNext.group(2);
            return resolveUrl(currentUrl, href != null ? href.replace("&amp;", "&") : null);
        }
        for (AnchorLink link : extractAnchors(html, currentUrl)) {
            String textLower = link.text().toLowerCase(Locale.ROOT);
            if ((textLower.equals("next") || textLower.equals("next >") || textLower.equals("›"))
                    && !link.url().equals(currentUrl)) {
                return link.url();
            }
        }
        return null;
    }

    public List<ProviderProduct> extractJsonLdProducts(String html, String pageUrl, String sourceName) {
        List<ProviderProduct> out = new ArrayList<>();
        if (!hasText(html)) return out;

        String pageDomain = ProviderUrlUtils.extractHostDomain(pageUrl);
        String defaultRetailer = pageDomain != null
                ? VendorDomainUtils.resolveIndianRetailerName(pageDomain)
                : sourceName;

        Matcher m = JSON_LD_PATTERN.matcher(html);
        while (m.find()) {
            String rawJson = m.group(1).trim();
            if (rawJson.isEmpty()) continue;
            try {
                JsonNode root = objectMapper.readTree(rawJson);
                collectJsonLdNodes(root, pageUrl, pageDomain, defaultRetailer, sourceName, out);
            } catch (Exception ignored) {
                // Skip malformed JSON-LD blocks cleanly
            }
        }
        return out;
    }

    public List<JsonNode> extractNextDataNodes(String html) {
        List<JsonNode> nodes = new ArrayList<>();
        if (!hasText(html)) return nodes;
        Matcher m = NEXT_DATA_PATTERN.matcher(html);
        while (m.find()) {
            try {
                nodes.add(objectMapper.readTree(m.group(1).trim()));
            } catch (Exception ignored) {
            }
        }
        return nodes;
    }

    private void collectJsonLdNodes(
            JsonNode node,
            String pageUrl,
            String pageDomain,
            String defaultRetailer,
            String sourceName,
            List<ProviderProduct> out
    ) {
        if (node == null || node.isNull()) return;
        if (node.isArray()) {
            for (JsonNode item : node) {
                collectJsonLdNodes(item, pageUrl, pageDomain, defaultRetailer, sourceName, out);
            }
            return;
        }
        if (!node.isObject()) return;

        if (node.has("@graph")) {
            collectJsonLdNodes(node.get("@graph"), pageUrl, pageDomain, defaultRetailer, sourceName, out);
        }

        String type = node.path("@type").asText("").toLowerCase(Locale.ROOT);
        if (type.contains("itemlist") && node.has("itemListElement")) {
            collectJsonLdNodes(node.get("itemListElement"), pageUrl, pageDomain, defaultRetailer, sourceName, out);
            return;
        }
        if (type.contains("listitem") && node.has("item")) {
            collectJsonLdNodes(node.get("item"), pageUrl, pageDomain, defaultRetailer, sourceName, out);
            return;
        }
        if (!type.contains("product")) {
            return;
        }

        String title = text(node, "name");
        if (!hasText(title)) return;

        String desc = text(node, "description");
        String imageUrl = extractJsonImage(node.path("image"));
        String brand = node.path("brand").isObject()
                ? text(node.path("brand"), "name")
                : text(node, "brand");
        Map<String, String> specs = new LinkedHashMap<>();
        if (hasText(brand)) {
            specs.put("Brand", brand);
        }

        JsonNode offers = node.path("offers");
        if (offers.isArray() && !offers.isEmpty()) {
            for (JsonNode offerNode : offers) {
                ProviderProduct p = buildFromOfferNode(title, desc, imageUrl, pageUrl, pageDomain, defaultRetailer, sourceName, specs, offerNode);
                if (p != null) out.add(p);
            }
        } else if (offers.isObject()) {
            if (offers.has("offers") && offers.get("offers").isArray()) {
                for (JsonNode nestedOffer : offers.get("offers")) {
                    ProviderProduct p = buildFromOfferNode(title, desc, imageUrl, pageUrl, pageDomain, defaultRetailer, sourceName, specs, nestedOffer);
                    if (p != null) out.add(p);
                }
            } else {
                ProviderProduct p = buildFromOfferNode(title, desc, imageUrl, pageUrl, pageDomain, defaultRetailer, sourceName, specs, offers);
                if (p != null) out.add(p);
            }
        }
    }

    private ProviderProduct buildFromOfferNode(
            String title,
            String desc,
            String imageUrl,
            String pageUrl,
            String pageDomain,
            String defaultRetailer,
            String sourceName,
            Map<String, String> baseSpecs,
            JsonNode offerNode
    ) {
        BigDecimal price = parsePositivePrice(firstNonBlank(
                text(offerNode, "price"),
                text(offerNode, "lowPrice")
        ));
        String currency = VendorDomainUtils.normalizeCurrency(text(offerNode, "priceCurrency"), "in");
        String offerUrl = firstNonBlank(ProviderUrlUtils.resolveDirectVendorUrl(text(offerNode, "url")), pageUrl);
        String sellerName = offerNode.path("seller").isObject()
                ? text(offerNode.path("seller"), "name")
                : text(offerNode, "seller");
        String retailer = hasText(sellerName) ? sellerName : "UNKNOWN";

        OfferAvailability availability = OfferAvailability.UNKNOWN;
        String availStr = text(offerNode, "availability");
        if (hasText(availStr)) {
            String lower = availStr.toLowerCase(Locale.ROOT);
            if (lower.contains("outofstock") || lower.contains("out_of_stock")) availability = OfferAvailability.OUT_OF_STOCK;
            else if (lower.contains("instock") || lower.contains("in_stock")) availability = OfferAvailability.IN_STOCK;
            else if (lower.contains("limited")) availability = OfferAvailability.LIMITED_STOCK;
        }

        return new ProviderProduct(
                title,
                retailer,
                pageDomain,
                null,
                price,
                null,
                currency,
                offerUrl,
                imageUrl,
                null,
                sourceName,
                availability,
                desc,
                null,
                Map.copyOf(baseSpecs)
        );
    }

    public Map<String, String> extractMetaTags(String html) {
        Map<String, String> map = new LinkedHashMap<>();
        if (!hasText(html)) return map;
        Matcher m = META_TAG_PATTERN.matcher(html);
        while (m.find()) {
            String attrs = m.group(1);
            String key = extractAttr(attrs, "property");
            if (!hasText(key)) key = extractAttr(attrs, "name");
            String content = extractAttr(attrs, "content");
            if (hasText(key) && hasText(content)) {
                map.putIfAbsent(key.toLowerCase(Locale.ROOT), decodeHtmlEntities(content).trim());
            }
        }
        return map;
    }

    public static String stripTags(String raw) {
        if (raw == null) return "";
        return decodeHtmlEntities(raw.replaceAll("(?is)<script[^>]*>.*?</script>", " ")
                .replaceAll("(?is)<style[^>]*>.*?</style>", " ")
                .replaceAll("<[^>]+>", " "))
                .replaceAll("\\s+", " ")
                .trim();
    }

    public static BigDecimal parsePositivePrice(String raw) {
        if (!hasText(raw)) return null;
        String cleaned = raw.replaceAll("[^0-9.]", "");
        if (cleaned.isEmpty()) return null;
        try {
            BigDecimal val = new BigDecimal(cleaned);
            return val.compareTo(BigDecimal.ZERO) > 0 ? val : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    public static String resolveUrl(String baseUrl, String href) {
        if (!hasText(href)) return null;
        String trimmed = decodeHtmlEntities(href).trim();
        if (trimmed.startsWith("javascript:") || trimmed.startsWith("mailto:") || trimmed.startsWith("tel:")) {
            return null;
        }
        try {
            URI resolved = URI.create(baseUrl).resolve(trimmed);
            String scheme = resolved.getScheme();
            if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) {
                return resolved.toString();
            }
        } catch (Exception ignored) {
            return null;
        }
        return null;
    }

    private static String extractAttr(String attrs, String name) {
        Matcher m = Pattern.compile(name + "\\s*=\\s*[\"']([^\"']*)[\"']", Pattern.CASE_INSENSITIVE).matcher(attrs);
        return m.find() ? m.group(1) : null;
    }

    private static String extractJsonImage(JsonNode imageNode) {
        if (imageNode == null || imageNode.isMissingNode() || imageNode.isNull()) return null;
        if (imageNode.isTextual()) return imageNode.asText();
        if (imageNode.isArray() && !imageNode.isEmpty()) return extractJsonImage(imageNode.get(0));
        if (imageNode.isObject()) return text(imageNode, "url");
        return null;
    }

    private static boolean isValidSpecPair(String key, String value) {
        return hasText(key) && hasText(value)
                && key.length() <= 60 && value.length() <= 240
                && !key.equalsIgnoreCase(value);
    }

    private static String decodeHtmlEntities(String text) {
        return text.replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&nbsp;", " ");
    }

    private static String text(JsonNode node, String field) {
        JsonNode val = node.path(field);
        if (val.isMissingNode() || val.isNull()) return null;
        String s = val.asText("").trim();
        return s.isEmpty() ? null : s;
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (hasText(v)) return v;
        }
        return null;
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
