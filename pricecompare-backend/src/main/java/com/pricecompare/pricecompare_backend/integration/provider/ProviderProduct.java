package com.pricecompare.pricecompare_backend.integration.provider;

import com.pricecompare.pricecompare_backend.enums.OfferAvailability;

import java.math.BigDecimal;
import java.util.Map;

public record ProviderProduct(
        String productTitle,
        String merchantName,
        String merchantDomain,
        String providerProductId,
        BigDecimal price,
        BigDecimal originalPrice,
        String currency,
        String productUrl,
        String imageUrl,
        String deliveryInformation,
        String providerName,
        OfferAvailability availability,
        String description,
        String stockNote,
        Map<String, String> specifications
) {
    public ProviderProduct(
            String productTitle,
            String merchantName,
            String merchantDomain,
            String providerProductId,
            BigDecimal price,
            BigDecimal originalPrice,
            String currency,
            String productUrl,
            String imageUrl,
            String deliveryInformation,
            String providerName,
            OfferAvailability availability
    ) {
        this(
                productTitle,
                merchantName,
                merchantDomain,
                providerProductId,
                price,
                originalPrice,
                currency,
                productUrl,
                imageUrl,
                deliveryInformation,
                providerName,
                availability,
                null,
                null,
                Map.of()
        );
    }

    public ProviderProduct(
            String productTitle,
            String merchantName,
            String merchantDomain,
            String providerProductId,
            BigDecimal price,
            BigDecimal originalPrice,
            String currency,
            String productUrl,
            String imageUrl,
            String deliveryInformation,
            String providerName,
            OfferAvailability availability,
            String description
    ) {
        this(
                productTitle,
                merchantName,
                merchantDomain,
                providerProductId,
                price,
                originalPrice,
                currency,
                productUrl,
                imageUrl,
                deliveryInformation,
                providerName,
                availability,
                description,
                null,
                Map.of()
        );
    }
}
