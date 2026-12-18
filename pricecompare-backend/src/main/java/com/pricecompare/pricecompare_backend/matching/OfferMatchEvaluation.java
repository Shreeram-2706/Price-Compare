package com.pricecompare.pricecompare_backend.matching;

import com.pricecompare.pricecompare_backend.dto.response.ProductOfferResponse;

import java.util.List;

/**
 * Complete explainable evaluation of a vendor offer against buyer requirements.
 */
public record OfferMatchEvaluation(
        ProductOfferResponse offer,
        NormalizedProductSpecs normalizedSpecs,
        NormalizedVendorData normalizedVendor,
        MatchClassification classification,
        double matchScore,
        List<SpecMatchDetail> details,
        List<String> matchedSpecs,
        List<String> missingSpecs,
        List<String> conflictingSpecs
) {
}
