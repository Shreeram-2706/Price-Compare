package com.pricecompare.pricecompare_backend.dto.response;

import java.math.BigDecimal;
import java.util.List;

/**
 * Additive Phase 3 procurement comparison summary attached to SearchResponse.
 */
public record ProcurementSummaryResponse(
        int requestedQuantity,
        int exactMatchCount,
        int compatibleAlternativeCount,
        int incompatibleCount,
        SingleVendorOption singleVendorOption,
        MultiVendorPlan multiVendorPlan,
        List<OfferMatchExplanation> topMatchExplanations
) {
    public record SingleVendorOption(
            String sellerName,
            String marketplace,
            String productName,
            BigDecimal unitPrice,
            BigDecimal productSubtotal,
            BigDecimal shippingCost,
            BigDecimal taxAmount,
            boolean taxInclusive,
            BigDecimal totalCost,
            String currency,
            Integer minimumOrderQty,
            boolean costVerified,
            String notes
    ) {}

    public record VendorAllocation(
            String sellerName,
            String marketplace,
            String productName,
            int allocatedQuantity,
            BigDecimal unitPrice,
            BigDecimal productSubtotal,
            BigDecimal shippingCost,
            BigDecimal taxAmount,
            BigDecimal subtotal,
            String currency
    ) {}

    public record MultiVendorPlan(
            int totalAllocatedQuantity,
            BigDecimal productSubtotal,
            BigDecimal shippingCost,
            BigDecimal taxAmount,
            BigDecimal totalCost,
            String currency,
            boolean costVerified,
            List<VendorAllocation> allocations,
            String notes
    ) {}

    public record OfferMatchExplanation(
            Long offerId,
            String productName,
            String sellerName,
            String marketplace,
            String classification,
            double matchScore,
            List<String> matchedSpecs,
            List<String> missingSpecs,
            List<String> conflictingSpecs
    ) {}
}
