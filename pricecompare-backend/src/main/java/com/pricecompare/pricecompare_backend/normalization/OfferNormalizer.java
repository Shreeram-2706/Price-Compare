package com.pricecompare.pricecompare_backend.normalization;

import com.pricecompare.pricecompare_backend.integration.provider.ProviderProduct;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderUrlUtils;
import com.pricecompare.pricecompare_backend.integration.provider.VendorDomainUtils;
import org.springframework.stereotype.Component;

/**
 * Foundational normalizer for discovered vendor offers, URLs, domains, and currencies.
 * Reuses {@link VendorDomainUtils} and {@link ProviderUrlUtils} in the new discovery pipeline.
 */
@Component
public class OfferNormalizer {

    public boolean isAcceptableVendorUrl(String url) {
        if (url == null || url.isBlank()) {
            return false;
        }
        String resolvedUrl = ProviderUrlUtils.resolveDirectVendorUrl(url);
        if (resolvedUrl == null || VendorDomainUtils.isSearchOrCategoryUrl(resolvedUrl)) {
            return false;
        }
        String domain = ProviderUrlUtils.extractHostDomain(resolvedUrl);
        return !VendorDomainUtils.isNonVendorDomain(domain);
    }

    public ProviderProduct normalize(ProviderProduct raw, String countryCode) {
        if (raw == null) {
            return null;
        }
        String resolvedUrl = ProviderUrlUtils.resolveDirectVendorUrl(raw.productUrl());
        String domain = raw.merchantDomain();
        if ((domain == null || domain.isBlank()) && resolvedUrl != null) {
            domain = ProviderUrlUtils.extractHostDomain(resolvedUrl);
        }
        String retailer = raw.merchantName();
        if ((retailer == null || retailer.isBlank()) && domain != null) {
            retailer = VendorDomainUtils.resolveIndianRetailerName(domain);
        }
        String currency = VendorDomainUtils.normalizeCurrency(raw.currency(), countryCode);

        return new ProviderProduct(
                raw.productTitle(),
                retailer,
                domain,
                raw.providerProductId(),
                raw.price(),
                raw.originalPrice(),
                currency,
                resolvedUrl != null ? resolvedUrl : raw.productUrl(),
                raw.imageUrl(),
                raw.deliveryInformation(),
                raw.providerName(),
                raw.availability(),
                raw.description(),
                raw.stockNote(),
                raw.specifications()
        );
    }
}
