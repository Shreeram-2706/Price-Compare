package com.pricecompare.pricecompare_backend.matching;

import com.pricecompare.pricecompare_backend.integration.provider.ProviderProduct;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Extracts structured specifications from product titles, descriptions, JSON-LD,
 * metadata, and scraped specification tables, normalizing units and preserving provenance.
 */
@Service
public class SpecificationExtractorService {

    private static final Pattern GSM_TEXT_PATTERN = Pattern.compile(
            "(?i)\\b(\\d+(?:\\.\\d+)?)\\s*(?:gsm|g\\s*/\\s*m\\s*[²2]|grams?\\s+per\\s+square\\s+met(?:re|er)s?)(?![a-z0-9])"
    );
    private static final Pattern PAPER_SIZE_PATTERN = Pattern.compile("(?i)\\b(A[0-6])\\b");
    private static final Pattern SPACED_PAPER_SIZE_PATTERN = Pattern.compile("(?i)\\b(A)\\s+([0-6])\\b");
    private static final Pattern SHEETS_PATTERN = Pattern.compile("(?i)\\b(\\d{2,5})\\s*(?:sheets?|pcs|pages)\\b");
    private static final Pattern PACK_OF_PATTERN = Pattern.compile("(?i)\\b(?:pack\\s+of\\s+(\\d+)|(\\d+)\\s*(?:reams?|packs?|boxes?|cartons?|bundles?))\\b");
    private static final Pattern COLOR_PATTERN = Pattern.compile(
            "(?i)\\b(white|black|blue|red|green|yellow|silver|grey|gray|pink|orange|ivory|cream|brown)\\b"
    );
    private static final Pattern MATERIAL_PATTERN = Pattern.compile(
            "(?i)\\b(wood\\s+pulp|recycled\\s+paper|virgin\\s+pulp|cotton|stainless\\s+steel|aluminum|aluminium|plastic|copper)\\b"
    );
    private static final Pattern DIMENSION_PATTERN = Pattern.compile(
            "(?i)\\b(\\d+(?:\\.\\d+)?)\\s*[x×*]\\s*(\\d+(?:\\.\\d+)?)(?:\\s*[x×*]\\s*(\\d+(?:\\.\\d+)?))?\\s*(mm|cm|inch|inches)\\b"
    );
    private static final Pattern WEIGHT_PATTERN = Pattern.compile("(?i)\\b(\\d+(?:\\.\\d+)?)\\s*(kg|kgs|kilograms?|g|gm|gms|grams?)\\b");
    private static final Pattern RAM_PATTERN = Pattern.compile("(?i)\\b(\\d{1,3})\\s*gb\\s*(?:ddr\\d\\s*)?ram\\b");
    private static final Pattern STORAGE_PATTERN = Pattern.compile("(?i)\\b(\\d{2,4})\\s*(gb|tb)\\s*(?:ssd|hdd|nvme|rom|storage)\\b");

    private static final List<String> KNOWN_PAPER_AND_TECH_BRANDS = List.of(
            "jk copier", "jk excel", "jk", "tnpl", "bilt", "century", "trident", "spb", "navneet",
            "classmate", "hp", "dell", "lenovo", "asus", "acer", "apple", "samsung", "milton", "cello"
    );

    private final SpecificationNormalizer normalizer;

    public SpecificationExtractorService(SpecificationNormalizer normalizer) {
        this.normalizer = normalizer;
    }

    public NormalizedProductSpecs extractFromProduct(ProviderProduct product, int requestedOrderQuantity) {
        if (product == null) {
            return new NormalizedProductSpecs(Map.of(), null, null, null, null);
        }
        Map<String, ExtractedSpecification> attrs = new LinkedHashMap<>();

        // 1. Scraped / JSON-LD / Table specifications (highest structured priority)
        if (product.specifications() != null) {
            product.specifications().forEach((k, v) -> putIfAbsentNormalized(attrs, k, v, "SCRAPED_SPEC"));
        }

        // 2. Title extraction
        extractFromFreeText(product.productTitle(), "TITLE", attrs);

        // 3. Description extraction (fills only missing attributes)
        extractFromFreeText(product.description(), "DESCRIPTION", attrs);

        Integer productQty = extractProductQuantity(attrs, product.productTitle(), product.description());
        Integer packageQty = extractPackageQuantity(attrs, product.productTitle(), product.description());

        BigDecimal unitPrice = null;
        BigDecimal totalPrice = null;
        if (product.price() != null && product.price().compareTo(BigDecimal.ZERO) > 0) {
            if (productQty != null && productQty > 0) {
                int effectiveUnits = (packageQty != null && packageQty > 1
                        && !isAmbiguousMultiUnit(product.productTitle(), product.description()))
                        ? productQty * packageQty
                        : productQty;
                unitPrice = product.price().divide(BigDecimal.valueOf(effectiveUnits), 4, RoundingMode.HALF_UP);
            }
            if (requestedOrderQuantity > 0) {
                totalPrice = product.price().multiply(BigDecimal.valueOf(requestedOrderQuantity));
            }
        }

        return new NormalizedProductSpecs(attrs, productQty, packageQty, unitPrice, totalPrice);
    }

    public NormalizedProductSpecs extractFromBuyerRequirements(String query, Map<String, String> requiredSpecs) {
        Map<String, ExtractedSpecification> attrs = new LinkedHashMap<>();
        if (requiredSpecs != null) {
            requiredSpecs.forEach((k, v) -> putIfAbsentNormalized(attrs, k, v, "BUYER_SPEC"));
        }
        extractFromFreeText(query, "QUERY", attrs);
        Integer productQty = extractProductQuantity(attrs, query, null);
        Integer packageQty = extractPackageQuantity(attrs, query, null);
        return new NormalizedProductSpecs(attrs, productQty, packageQty, null, null);
    }

    private void extractFromFreeText(String text, String source, Map<String, ExtractedSpecification> attrs) {
        if (text == null || text.isBlank()) {
            return;
        }
        Matcher gsm = GSM_TEXT_PATTERN.matcher(text);
        if (gsm.find()) {
            putIfAbsentNormalized(attrs, "gsm", gsm.group(0), source);
        }
        Matcher size = PAPER_SIZE_PATTERN.matcher(text);
        if (size.find()) {
            putIfAbsentNormalized(attrs, "size", size.group(1), source);
        } else {
            String lowerText = text.toLowerCase(Locale.ROOT);
            if (SpecificationNormalizer.hasPaperSizeContext(lowerText)) {
                Matcher spacedSize = SPACED_PAPER_SIZE_PATTERN.matcher(text);
                if (spacedSize.find()) {
                    putIfAbsentNormalized(attrs, "size", "A" + spacedSize.group(2) + " paper", source);
                }
            }
        }
        Matcher sheets = SHEETS_PATTERN.matcher(text);
        if (sheets.find()) {
            putIfAbsentNormalized(attrs, "quantity", sheets.group(0), source);
        }
        Matcher pack = PACK_OF_PATTERN.matcher(text);
        if (pack.find()) {
            putIfAbsentNormalized(attrs, "packSize", pack.group(0), source);
        }
        Matcher color = COLOR_PATTERN.matcher(text);
        if (color.find()) {
            putIfAbsentNormalized(attrs, "color", color.group(1), source);
        }
        Matcher material = MATERIAL_PATTERN.matcher(text);
        if (material.find()) {
            putIfAbsentNormalized(attrs, "material", material.group(1), source);
        }
        Matcher dims = DIMENSION_PATTERN.matcher(text);
        if (dims.find()) {
            putIfAbsentNormalized(attrs, "dimensions", dims.group(0), source);
        }
        Matcher weight = WEIGHT_PATTERN.matcher(text);
        if (weight.find()) {
            putIfAbsentNormalized(attrs, "weight", weight.group(0), source);
        }
        Matcher ram = RAM_PATTERN.matcher(text);
        if (ram.find()) {
            putIfAbsentNormalized(attrs, "ram", ram.group(1) + " GB", source);
        }
        Matcher storage = STORAGE_PATTERN.matcher(text);
        if (storage.find()) {
            putIfAbsentNormalized(attrs, "storage", storage.group(1) + " " + storage.group(2), source);
        }
        if (!attrs.containsKey("brand")) {
            String lower = text.toLowerCase(Locale.ROOT);
            for (String brand : KNOWN_PAPER_AND_TECH_BRANDS) {
                if (lower.matches(".*(?<![a-z0-9])" + Pattern.quote(brand) + "(?![a-z0-9]).*")) {
                    String canonicalBrand = brand.startsWith("jk") ? "JK" : brand;
                    putIfAbsentNormalized(attrs, "brand", canonicalBrand, source);
                    break;
                }
            }
        }
    }

    private void putIfAbsentNormalized(
            Map<String, ExtractedSpecification> attrs,
            String rawKey,
            String rawValue,
            String source
    ) {
        ExtractedSpecification spec = normalizer.normalize(rawKey, rawValue, source);
        if (spec != null && !attrs.containsKey(spec.canonicalKey())) {
            attrs.put(spec.canonicalKey(), spec);
        }
    }

    private static boolean isAmbiguousMultiUnit(String title, String desc) {
        String combined = ((title != null ? title : "") + " " + (desc != null ? desc : "")).toLowerCase(Locale.ROOT);
        // Reject assuming sheets*cartons when both carton/bundle and ream appear ambiguously without explicit per-pack breakdown
        return (combined.contains("carton") || combined.contains("bundle")) && combined.contains("ream");
    }

    private static Integer extractProductQuantity(Map<String, ExtractedSpecification> attrs, String title, String desc) {
        ExtractedSpecification qty = attrs.get("quantity");
        if (qty != null && qty.numericValue() != null) {
            return qty.numericValue().intValue();
        }
        String combined = (title != null ? title : "") + " " + (desc != null ? desc : "");
        Matcher m = SHEETS_PATTERN.matcher(combined);
        if (m.find()) {
            return Integer.parseInt(m.group(1));
        }
        return null;
    }

    private static Integer extractPackageQuantity(Map<String, ExtractedSpecification> attrs, String title, String desc) {
        ExtractedSpecification pack = attrs.get("packSize");
        if (pack != null && pack.numericValue() != null) {
            return pack.numericValue().intValue();
        }
        String combined = (title != null ? title : "") + " " + (desc != null ? desc : "");
        Matcher m = PACK_OF_PATTERN.matcher(combined);
        if (m.find()) {
            String g = m.group(1) != null ? m.group(1) : m.group(2);
            return Integer.parseInt(g);
        }
        return null;
    }
}
