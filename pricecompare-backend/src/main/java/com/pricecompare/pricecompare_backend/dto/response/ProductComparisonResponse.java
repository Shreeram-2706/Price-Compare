
package com.pricecompare.pricecompare_backend.dto.response;

import java.math.BigDecimal;
import java.util.List;

public record ProductComparisonResponse(
        String productName,
        String imageUrl,
        String currency,
        BigDecimal lowestPrice,
        BigDecimal highestPrice,
        Integer retailerCount,
        List<ProductOfferResponse> offers
) {
}
