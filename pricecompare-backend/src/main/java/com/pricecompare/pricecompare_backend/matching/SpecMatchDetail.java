package com.pricecompare.pricecompare_backend.matching;

/**
 * Per-attribute explainability record for weighted specification matching.
 */
public record SpecMatchDetail(
        String attribute,
        String requiredValue,
        String offeredValue,
        String status,
        double weight,
        String reason
) {
}
