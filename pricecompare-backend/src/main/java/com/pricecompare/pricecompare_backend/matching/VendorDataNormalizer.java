package com.pricecompare.pricecompare_backend.matching;

import com.pricecompare.pricecompare_backend.dto.response.ProductOfferResponse;
import com.pricecompare.pricecompare_backend.enums.OfferAvailability;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderUrlUtils;
import com.pricecompare.pricecompare_backend.integration.provider.VendorDomainUtils;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Normalizes vendor attributes while keeping marketplace names separate from actual sellers
 * and preserving UNKNOWN when seller information is unavailable.
 */
@Service
public class VendorDataNormalizer {

    private static final Pattern SHIPPING_COST_PATTERN = Pattern.compile("(?i)(?:shipping|delivery)\\s*[:\\-]?\\s*(?:₹|rs\\.?|inr)\\s*(\\d+(?:\\.\\d+)?)");

    public NormalizedVendorData normalize(ProductOfferResponse offer) {
        if (offer == null) {
            return new NormalizedVendorData("UNKNOWN", "UNKNOWN", "unknown", null, null, "INR", OfferAvailability.UNKNOWN, null, null, null, null);
        }

        String marketplace = (offer.sourceProvider() != null && !offer.sourceProvider().isBlank())
                ? offer.sourceProvider().trim()
                : resolveMarketplaceFromUrl(offer.productUrl());

        String seller = resolveActualSeller(offer, marketplace);
        String canonicalSellerKey = canonicalizeSellerKey(seller);
        String resolvedUrl = ProviderUrlUtils.resolveDirectVendorUrl(offer.productUrl());
        String currency = VendorDomainUtils.normalizeCurrency(offer.currency(), "in");
        OfferAvailability availability = offer.availability() != null ? offer.availability() : OfferAvailability.UNKNOWN;

        BigDecimal shippingCost = extractShippingCost(offer.deliveryInfo(), offer.specifications());
        TaxExtraction tax = extractTaxAmount(offer.price(), offer.deliveryInfo(), offer.specifications());

        return new NormalizedVendorData(
                marketplace,
                seller,
                canonicalSellerKey,
                resolvedUrl != null ? resolvedUrl : offer.productUrl(),
                offer.price(),
                currency,
                availability,
                offer.minimumOrderQty(),
                offer.deliveryInfo(),
                shippingCost,
                tax.amount(),
                tax.inclusive(),
                extractAvailableStock(offer.stockNote(), offer.specifications())
        );
    }

    private String resolveActualSeller(ProductOfferResponse offer, String marketplace) {
        if (offer.specifications() != null) {
            for (Map.Entry<String, String> entry : offer.specifications().entrySet()) {
                if (entry.getKey() != null && entry.getKey().equalsIgnoreCase("Seller")
                        && entry.getValue() != null && !entry.getValue().isBlank()) {
                    return cleanSellerPrefix(entry.getValue().trim(), marketplace);
                }
            }
        }
        String raw = offer.retailer();
        if (raw == null || raw.isBlank() || raw.equalsIgnoreCase("UNKNOWN")) {
            return "UNKNOWN";
        }
        String cleaned = cleanSellerPrefix(raw.trim(), marketplace);
        if (cleaned.isEmpty() || cleaned.equalsIgnoreCase(marketplace)) {
            return "UNKNOWN";
        }
        return cleaned;
    }

    private static String cleanSellerPrefix(String raw, String marketplace) {
        if (marketplace != null && !marketplace.isBlank()) {
            String prefix = marketplace + " - ";
            if (raw.startsWith(prefix)) {
                return raw.substring(prefix.length()).trim();
            }
        }
        return raw;
    }

    private static String resolveMarketplaceFromUrl(String url) {
        String domain = ProviderUrlUtils.extractHostDomain(url);
        if (domain == null) return "UNKNOWN";
        return VendorDomainUtils.resolveIndianRetailerName(domain);
    }

    private record TaxExtraction(BigDecimal amount, boolean inclusive) {}

    private static BigDecimal extractShippingCost(String deliveryInfo, Map<String, String> specs) {
        StringBuilder sources = new StringBuilder();
        if (deliveryInfo != null) sources.append(deliveryInfo).append(' ');
        if (specs != null) {
            specs.forEach((k, v) -> {
                if (k != null && k.toLowerCase(Locale.ROOT).contains("shipping") && v != null) {
                    sources.append(v).append(' ');
                }
            });
        }
        String text = sources.toString().trim();
        if (text.isEmpty()) {
            return null;
        }
        String lower = text.toLowerCase(Locale.ROOT);
        if (lower.contains("free delivery") || lower.contains("free shipping")) {
            return BigDecimal.ZERO;
        }
        Matcher m = SHIPPING_COST_PATTERN.matcher(text);
        if (m.find()) {
            try {
                return new BigDecimal(m.group(1));
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static TaxExtraction extractTaxAmount(BigDecimal productPrice, String deliveryInfo, Map<String, String> specs) {
        StringBuilder combined = new StringBuilder();
        if (deliveryInfo != null) combined.append(deliveryInfo).append(' ');
        if (specs != null) {
            specs.forEach((k, v) -> {
                if (k != null && v != null) {
                    String kl = k.toLowerCase(Locale.ROOT);
                    if (kl.contains("tax") || kl.contains("gst")) {
                        combined.append(v).append(' ');
                    }
                }
            });
        }
        String text = combined.toString().trim();
        String lower = text.toLowerCase(Locale.ROOT);
        if (lower.contains("inclusive of all taxes") || lower.contains("gst included") || lower.contains("incl. of all taxes")) {
            return new TaxExtraction(BigDecimal.ZERO, true);
        }
        if (specs != null) {
            for (Map.Entry<String, String> e : specs.entrySet()) {
                if (e.getKey() != null && (e.getKey().equalsIgnoreCase("Tax") || e.getKey().equalsIgnoreCase("GST Amount"))
                        && e.getValue() != null) {
                    String num = e.getValue().replaceAll("[^0-9.]", "");
                    if (!num.isEmpty()) {
                        try {
                            return new TaxExtraction(new BigDecimal(num), false);
                        } catch (NumberFormatException ignored) {
                            return new TaxExtraction(null, false);
                        }
                    }
                }
            }
        }
        return new TaxExtraction(null, false);
    }

    private static Integer extractAvailableStock(String stockNote, Map<String, String> specs) {
        StringBuilder sb = new StringBuilder();
        if (stockNote != null) sb.append(stockNote).append(' ');
        if (specs != null && specs.get("Available Stock") != null) sb.append(specs.get("Available Stock"));
        String text = sb.toString().trim();
        if (text.isEmpty()) return null;
        Matcher m = Pattern.compile("(?i)(?:only\\s+)?(\\d+)\\s+(?:left|in\\s+stock|available|units?\\s+available)").matcher(text);
        if (m.find()) {
            try {
                return Integer.parseInt(m.group(1));
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    public static String canonicalizeSellerKey(String sellerName) {
        if (sellerName == null || sellerName.isBlank() || sellerName.equalsIgnoreCase("UNKNOWN")) {
            return "unknown";
        }
        String cleaned = sellerName.toLowerCase(Locale.ROOT)
                .replaceAll("\\b(private|pvt|limited|ltd|llp|inc|corp|company|co|global|enterprises|traders|mart)\\b", " ")
                .replaceAll("[^a-z0-9]+", "");
        return cleaned.isBlank() ? sellerName.toLowerCase(Locale.ROOT).trim() : cleaned;
    }
}
