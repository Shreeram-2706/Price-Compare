package com.pricecompare.pricecompare_backend.matching;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Normalized product specification bundle distinguishing product quantity,
 * package quantity, unit price, and total price.
 */
public record NormalizedProductSpecs(
        Map<String, ExtractedSpecification> attributes,
        Integer productQuantity,
        Integer packageQuantity,
        BigDecimal unitPrice,
        BigDecimal totalPrice
) {
    public NormalizedProductSpecs {
        attributes = attributes == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(attributes));
    }

    public ExtractedSpecification get(String canonicalKey) {
        return canonicalKey == null ? null : attributes.get(canonicalKey);
    }

    public Map<String, String> toDisplayMap() {
        Map<String, String> display = new LinkedHashMap<>();
        attributes.forEach((k, v) -> display.put(k, v.normalizedValue()));
        return Collections.unmodifiableMap(display);
    }
}
