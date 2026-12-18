package com.pricecompare.pricecompare_backend.matching;

import com.pricecompare.pricecompare_backend.enums.OfferAvailability;

import java.math.BigDecimal;

/**
 * Normalized vendor/seller metadata separating marketplace from individual seller.
 */
public record NormalizedVendorData(
        String marketplaceName,
        String actualSellerName,
        String canonicalSellerKey,
        String productUrl,
        BigDecimal price,
        String currency,
        OfferAvailability availability,
        Integer minimumOrderQty,
        String deliveryInfo,
        BigDecimal shippingCost,
        BigDecimal taxAmount,
        boolean taxInclusive,
        Integer availableStock
) {
    public NormalizedVendorData(
            String marketplaceName,
            String actualSellerName,
            String canonicalSellerKey,
            String productUrl,
            BigDecimal price,
            String currency,
            OfferAvailability availability,
            Integer minimumOrderQty,
            String deliveryInfo,
            BigDecimal shippingCost,
            BigDecimal taxAmount
    ) {
        this(marketplaceName, actualSellerName, canonicalSellerKey, productUrl, price, currency,
                availability, minimumOrderQty, deliveryInfo, shippingCost, taxAmount, false, null);
    }
}
