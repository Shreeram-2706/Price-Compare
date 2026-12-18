package com.pricecompare.pricecompare_backend.matching;

import com.pricecompare.pricecompare_backend.dto.response.ProcurementSummaryResponse;
import com.pricecompare.pricecompare_backend.dto.response.ProcurementSummaryResponse.MultiVendorPlan;
import com.pricecompare.pricecompare_backend.dto.response.ProcurementSummaryResponse.OfferMatchExplanation;
import com.pricecompare.pricecompare_backend.dto.response.ProcurementSummaryResponse.SingleVendorOption;
import com.pricecompare.pricecompare_backend.dto.response.ProcurementSummaryResponse.VendorAllocation;
import com.pricecompare.pricecompare_backend.enums.OfferAvailability;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Compares individual vendor offers and builds centralized single-vendor
 * and combined multi-vendor procurement plans without fabricating missing costs or stock.
 */
@Service
public class ProcurementComparisonService {

    public ProcurementSummaryResponse buildSummary(
            List<OfferMatchEvaluation> evaluations,
            int requestedQuantity
    ) {
        int qty = Math.max(1, requestedQuantity);
        if (evaluations == null || evaluations.isEmpty()) {
            return new ProcurementSummaryResponse(qty, 0, 0, 0, null, null, List.of());
        }

        int exactCount = (int) evaluations.stream()
                .filter(e -> e.classification() == MatchClassification.EXACT_MATCH)
                .count();
        int compatCount = (int) evaluations.stream()
                .filter(e -> e.classification() == MatchClassification.COMPATIBLE_ALTERNATIVE)
                .count();
        int incompCount = (int) evaluations.stream()
                .filter(e -> e.classification() == MatchClassification.INCOMPATIBLE)
                .count();

        List<OfferMatchEvaluation> eligible = evaluations.stream()
                .filter(e -> e.classification() != MatchClassification.INCOMPATIBLE)
                .filter(e -> e.normalizedVendor().availability() != OfferAvailability.OUT_OF_STOCK)
                .filter(e -> e.normalizedVendor().price() != null
                        && e.normalizedVendor().price().compareTo(BigDecimal.ZERO) > 0)
                .sorted(Comparator
                        .comparing((OfferMatchEvaluation e) -> e.classification() == MatchClassification.EXACT_MATCH ? 0 : 1)
                        .thenComparing(e -> e.normalizedVendor().price()))
                .toList();

        SingleVendorOption singleOption = computeSingleVendorOption(eligible, qty);
        MultiVendorPlan multiPlan = computeMultiVendorPlan(eligible, qty, singleOption);

        List<OfferMatchExplanation> explanations = evaluations.stream()
                .limit(15)
                .map(e -> new OfferMatchExplanation(
                        e.offer().offerId(),
                        e.offer().productName(),
                        e.normalizedVendor().actualSellerName(),
                        e.normalizedVendor().marketplaceName(),
                        e.classification().name(),
                        e.matchScore(),
                        e.matchedSpecs(),
                        e.missingSpecs(),
                        e.conflictingSpecs()
                ))
                .toList();

        return new ProcurementSummaryResponse(
                qty,
                exactCount,
                compatCount,
                incompCount,
                singleOption,
                multiPlan,
                explanations
        );
    }

    private SingleVendorOption computeSingleVendorOption(List<OfferMatchEvaluation> eligible, int qty) {
        for (OfferMatchEvaluation eval : eligible) {
            NormalizedVendorData v = eval.normalizedVendor();
            Integer moq = v.minimumOrderQty();
            if (moq != null && qty < moq) {
                continue;
            }
            if (v.availableStock() != null && qty > v.availableStock()) {
                continue;
            }

            BigDecimal productSubtotal = v.price().multiply(BigDecimal.valueOf(qty));
            BigDecimal total = productSubtotal;
            boolean shippingKnown = v.shippingCost() != null;
            boolean taxKnown = v.taxAmount() != null || v.taxInclusive();
            boolean availabilityVerified = v.availability() == OfferAvailability.IN_STOCK
                    || (v.availability() == OfferAvailability.LIMITED_STOCK && v.availableStock() != null && v.availableStock() >= qty);

            StringBuilder notes = new StringBuilder("Subtotal ").append(productSubtotal);
            if (shippingKnown) {
                total = total.add(v.shippingCost());
                notes.append(v.shippingCost().compareTo(BigDecimal.ZERO) == 0
                        ? " + free shipping"
                        : " + shipping " + v.shippingCost());
            } else {
                notes.append(" (shipping UNKNOWN)");
            }
            if (v.taxInclusive()) {
                notes.append(" (tax inclusive)");
            } else if (v.taxAmount() != null) {
                total = total.add(v.taxAmount());
                notes.append(" + tax ").append(v.taxAmount());
            } else {
                notes.append(" (tax UNKNOWN)");
            }
            if (!availabilityVerified) {
                notes.append(" (availability unverified)");
            }

            boolean costVerified = shippingKnown && taxKnown && availabilityVerified;
            return new SingleVendorOption(
                    v.actualSellerName(),
                    v.marketplaceName(),
                    eval.offer().productName(),
                    v.price(),
                    productSubtotal,
                    v.shippingCost(),
                    v.taxAmount(),
                    v.taxInclusive(),
                    total,
                    v.currency(),
                    moq,
                    costVerified,
                    notes.toString()
            );
        }
        return null;
    }

    private MultiVendorPlan computeMultiVendorPlan(
            List<OfferMatchEvaluation> eligible,
            int qty,
            SingleVendorOption singleOption
    ) {
        if (eligible.isEmpty()) {
            return null;
        }
        List<VendorAllocation> allocations = new ArrayList<>();
        int remaining = qty;
        BigDecimal totalProductSubtotal = BigDecimal.ZERO;
        BigDecimal totalShipping = BigDecimal.ZERO;
        BigDecimal totalTax = BigDecimal.ZERO;
        BigDecimal total = BigDecimal.ZERO;
        String currency = eligible.get(0).normalizedVendor().currency();
        boolean allShippingKnown = true;
        boolean allTaxKnown = true;
        boolean allAvailabilityKnown = true;

        for (OfferMatchEvaluation eval : eligible) {
            if (remaining <= 0) break;
            NormalizedVendorData v = eval.normalizedVendor();
            int moq = v.minimumOrderQty() != null ? v.minimumOrderQty() : 1;
            if (remaining < moq) {
                continue;
            }
            int maxByStock = v.availableStock() != null ? v.availableStock() : remaining;
            if (maxByStock < moq || maxByStock <= 0) {
                continue;
            }

            int targetAllocate;
            if (eligible.size() > 1 && qty > 1 && allocations.isEmpty() && v.availableStock() == null) {
                targetAllocate = Math.max(moq, qty / 2);
            } else {
                targetAllocate = remaining;
            }
            int allocate = Math.min(Math.min(targetAllocate, maxByStock), remaining);
            if (allocate < moq) {
                continue;
            }

            BigDecimal itemSubtotal = v.price().multiply(BigDecimal.valueOf(allocate));
            BigDecimal itemTotal = itemSubtotal;
            totalProductSubtotal = totalProductSubtotal.add(itemSubtotal);

            if (v.shippingCost() != null) {
                itemTotal = itemTotal.add(v.shippingCost());
                totalShipping = totalShipping.add(v.shippingCost());
            } else {
                allShippingKnown = false;
            }
            if (!v.taxInclusive()) {
                if (v.taxAmount() != null) {
                    itemTotal = itemTotal.add(v.taxAmount());
                    totalTax = totalTax.add(v.taxAmount());
                } else {
                    allTaxKnown = false;
                }
            }
            if (v.availability() == OfferAvailability.UNKNOWN) {
                allAvailabilityKnown = false;
            }

            total = total.add(itemTotal);
            allocations.add(new VendorAllocation(
                    v.actualSellerName(),
                    v.marketplaceName(),
                    eval.offer().productName(),
                    allocate,
                    v.price(),
                    itemSubtotal,
                    v.shippingCost(),
                    v.taxAmount(),
                    itemTotal,
                    v.currency()
            ));
            remaining -= allocate;
        }

        if (allocations.isEmpty()) {
            return null;
        }
        int allocatedQty = qty - remaining;
        boolean fullQuantityCovered = remaining == 0;
        boolean costVerified = fullQuantityCovered && allShippingKnown && allTaxKnown && allAvailabilityKnown;

        StringBuilder notes = new StringBuilder();
        if (fullQuantityCovered) {
            notes.append("Combined allocation covers full quantity (").append(allocatedQty).append(")");
        } else {
            notes.append("Incomplete allocation (").append(allocatedQty).append(" of ").append(qty).append(") due to MOQ/stock constraints");
        }

        // Only display savings when BOTH options have verified costs and fulfill the same requested quantity
        if (singleOption != null && singleOption.costVerified() && costVerified && fullQuantityCovered) {
            int cmp = total.compareTo(singleOption.totalCost());
            if (cmp < 0) {
                notes.append("; saves ").append(singleOption.totalCost().subtract(total)).append(" vs single-vendor option");
            } else if (cmp > 0) {
                notes.append("; single-vendor option is cheaper by ").append(total.subtract(singleOption.totalCost()));
            } else {
                notes.append("; matches single-vendor total cost");
            }
        } else {
            notes.append("; savings unverified (shipping, tax, or availability missing for one or more options)");
        }

        return new MultiVendorPlan(
                allocatedQty,
                totalProductSubtotal,
                allShippingKnown ? totalShipping : null,
                allTaxKnown ? totalTax : null,
                total,
                currency,
                costVerified,
                List.copyOf(allocations),
                notes.toString()
        );
    }
}
