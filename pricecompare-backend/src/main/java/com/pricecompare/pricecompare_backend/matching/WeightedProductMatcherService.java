package com.pricecompare.pricecompare_backend.matching;

import com.pricecompare.pricecompare_backend.dto.request.SearchRequest;
import com.pricecompare.pricecompare_backend.dto.response.ProductOfferResponse;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderProduct;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Weighted, explainable specification-based matching engine.
 * Classifies offers into EXACT_MATCH, COMPATIBLE_ALTERNATIVE, or INCOMPATIBLE
 * without fabricating missing specifications.
 */
@Service
public class WeightedProductMatcherService {

    private static final Map<String, Double> ATTRIBUTE_WEIGHTS = Map.ofEntries(
            Map.entry("size", 3.0),
            Map.entry("gsm", 3.0),
            Map.entry("ram", 3.0),
            Map.entry("storage", 3.0),
            Map.entry("processor", 3.0),
            Map.entry("brand", 2.0),
            Map.entry("model", 2.5),
            Map.entry("packSize", 2.0),
            Map.entry("quantity", 2.0),
            Map.entry("os", 2.0),
            Map.entry("color", 1.5),
            Map.entry("material", 1.5),
            Map.entry("dimensions", 1.5),
            Map.entry("weight", 1.5),
            Map.entry("displaySize", 1.5)
    );

    private static final Set<String> CRITICAL_CONFLICT_KEYS = Set.of(
            "size", "gsm", "ram", "storage", "processor", "brand", "model"
    );

    private final SpecificationExtractorService extractorService;
    private final SpecificationNormalizer normalizer;

    public WeightedProductMatcherService(
            SpecificationExtractorService extractorService,
            SpecificationNormalizer normalizer
    ) {
        this.extractorService = extractorService;
        this.normalizer = normalizer;
    }

    public OfferMatchEvaluation evaluateOffer(
            ProductOfferResponse offer,
            NormalizedVendorData normalizedVendor,
            SearchRequest request
    ) {
        NormalizedProductSpecs required = extractorService.extractFromBuyerRequirements(
                request != null ? request.query() : "",
                request != null ? request.requiredSpecs() : Map.of()
        );

        ProviderProduct asProvider = new ProviderProduct(
                offer.productName(),
                offer.retailer(),
                null,
                null,
                offer.price(),
                offer.mrp(),
                offer.currency(),
                offer.productUrl(),
                offer.imageUrl(),
                offer.deliveryInfo(),
                offer.sourceProvider(),
                offer.availability(),
                offer.description(),
                offer.stockNote(),
                offer.specifications()
        );
        int orderQty = request != null ? request.resolvedOrderQuantity() : 1;
        NormalizedProductSpecs offered = extractorService.extractFromProduct(asProvider, orderQty);

        if (required.attributes().isEmpty()) {
            return new OfferMatchEvaluation(
                    offer,
                    offered,
                    normalizedVendor,
                    MatchClassification.COMPATIBLE_ALTERNATIVE,
                    100.0,
                    List.of(),
                    List.of(),
                    List.of(),
                    List.of()
            );
        }

        List<SpecMatchDetail> details = new ArrayList<>();
        List<String> matched = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        List<String> conflicts = new ArrayList<>();

        double totalWeight = 0.0;
        double earnedWeight = 0.0;
        boolean hasCriticalConflict = false;

        for (Map.Entry<String, ExtractedSpecification> entry : required.attributes().entrySet()) {
            String key = entry.getKey();
            ExtractedSpecification reqSpec = entry.getValue();
            if (isAnyPreference(reqSpec.normalizedValue())) {
                continue;
            }

            double weight = ATTRIBUTE_WEIGHTS.getOrDefault(key, 2.0);
            totalWeight += weight;

            ExtractedSpecification offSpec = offered.get(key);
            if (offSpec == null) {
                missing.add(key);
                details.add(new SpecMatchDetail(
                        key, reqSpec.normalizedValue(), "UNKNOWN", "MISSING", weight,
                        "Specification not exposed in product data"
                ));
                continue;
            }

            if (valuesMatch(reqSpec, offSpec)) {
                earnedWeight += weight;
                matched.add(key);
                details.add(new SpecMatchDetail(
                        key, reqSpec.normalizedValue(), offSpec.normalizedValue(), "MATCHED", weight,
                        "Normalized values match"
                ));
            } else if (isCompatibleVariant(key, reqSpec, offSpec)) {
                earnedWeight += weight * 0.6;
                matched.add(key);
                details.add(new SpecMatchDetail(
                        key, reqSpec.normalizedValue(), offSpec.normalizedValue(), "COMPATIBLE", weight,
                        "Compatible variant of requested specification"
                ));
            } else {
                conflicts.add(key);
                if (CRITICAL_CONFLICT_KEYS.contains(key)) {
                    hasCriticalConflict = true;
                }
                details.add(new SpecMatchDetail(
                        key, reqSpec.normalizedValue(), offSpec.normalizedValue(), "CONFLICT", weight,
                        "Offered value conflicts with requirement"
                ));
            }
        }

        double score = totalWeight > 0 ? Math.round((earnedWeight / totalWeight) * 1000.0) / 10.0 : 100.0;

        MatchClassification classification;
        if (hasCriticalConflict || !conflicts.isEmpty()) {
            classification = MatchClassification.INCOMPATIBLE;
        } else if (missing.isEmpty()) {
            classification = MatchClassification.EXACT_MATCH;
        } else {
            classification = MatchClassification.COMPATIBLE_ALTERNATIVE;
        }

        return new OfferMatchEvaluation(
                offer,
                offered,
                normalizedVendor,
                classification,
                score,
                List.copyOf(details),
                List.copyOf(matched),
                List.copyOf(missing),
                List.copyOf(conflicts)
        );
    }

    private boolean valuesMatch(ExtractedSpecification req, ExtractedSpecification off) {
        if (req.numericValue() != null && off.numericValue() != null
                && Objects.equals(req.unit(), off.unit())) {
            return Math.abs(req.numericValue() - off.numericValue()) < 0.001;
        }
        String rNorm = req.normalizedValue().trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        String oNorm = off.normalizedValue().trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
        if (rNorm.equals(oNorm)) {
            return true;
        }
        // Fallback: check word-boundary containment for multi-word brand/model values
        return oNorm.matches(".*(?<![a-z0-9])" + java.util.regex.Pattern.quote(rNorm) + "(?![a-z0-9]).*");
    }

    private boolean isCompatibleVariant(String key, ExtractedSpecification req, ExtractedSpecification off) {
        if ("color".equals(key)) {
            String r = req.normalizedValue().toLowerCase(Locale.ROOT);
            String o = off.normalizedValue().toLowerCase(Locale.ROOT);
            return (r.equals("grey") && o.equals("gray")) || (r.equals("gray") && o.equals("grey"));
        }
        return false;
    }

    private static boolean isAnyPreference(String value) {
        if (value == null) return true;
        String lower = value.trim().toLowerCase(Locale.ROOT);
        return lower.isEmpty()
                || lower.equals("any")
                || lower.equals("any brand")
                || lower.equals("no preference")
                || lower.equals("not specified");
    }
}
