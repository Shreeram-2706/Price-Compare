package com.pricecompare.pricecompare_backend.dto.response;

import com.pricecompare.pricecompare_backend.enums.OfferAvailability;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;

public record ProductOfferResponse(
        Long offerId,
        String productName,
        String description,
        String retailer,
        BigDecimal price,
        BigDecimal mrp,
        String currency,
        String productUrl,
        String imageUrl,
        OfferAvailability availability,
        String stockNote,
        String deliveryInfo,
        Map<String, String> specifications,
        String sourceProvider,
        Instant lastVerifiedAt,
        boolean wholesaleSupplier,
        Integer minimumOrderQty
) {
}
