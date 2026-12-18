package com.pricecompare.pricecompare_backend.matching;

/**
 * Single extracted and normalized specification attribute with provenance.
 */
public record ExtractedSpecification(
        String canonicalKey,
        String normalizedValue,
        String originalValue,
        String source,
        Double numericValue,
        String unit
) {
}
