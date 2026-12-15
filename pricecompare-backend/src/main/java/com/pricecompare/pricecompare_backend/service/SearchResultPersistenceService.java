package com.pricecompare.pricecompare_backend.service;

import com.pricecompare.pricecompare_backend.dto.response.ProductOfferResponse;
import com.pricecompare.pricecompare_backend.entity.PriceSnapshot;
import com.pricecompare.pricecompare_backend.entity.Product;
import com.pricecompare.pricecompare_backend.entity.ProductOffer;
import com.pricecompare.pricecompare_backend.entity.Retailer;
import com.pricecompare.pricecompare_backend.entity.SearchExecution;
import com.pricecompare.pricecompare_backend.enums.OfferAvailability;
import com.pricecompare.pricecompare_backend.enums.SearchStatus;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderProduct;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderSearchResult;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderUrlUtils;
import com.pricecompare.pricecompare_backend.repository.PriceSnapshotRepository;
import com.pricecompare.pricecompare_backend.repository.ProductOfferRepository;
import com.pricecompare.pricecompare_backend.repository.ProductRepository;
import com.pricecompare.pricecompare_backend.repository.SearchExecutionRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

@Service
public class SearchResultPersistenceService {

    private static final Logger log = LoggerFactory.getLogger(SearchResultPersistenceService.class);

    private final ProductRepository productRepository;
    private final ProductOfferRepository offerRepository;
    private final PriceSnapshotRepository snapshotRepository;
    private final SearchExecutionRepository searchRepository;
    private final ProductMatchingService productMatchingService;
    private final RetailerResolverService retailerResolverService;

    public SearchResultPersistenceService(
            ProductRepository productRepository,
            ProductOfferRepository offerRepository,
            PriceSnapshotRepository snapshotRepository,
            SearchExecutionRepository searchRepository,
            ProductMatchingService productMatchingService,
            RetailerResolverService retailerResolverService
    ) {
        this.productRepository = productRepository;
        this.offerRepository = offerRepository;
        this.snapshotRepository = snapshotRepository;
        this.searchRepository = searchRepository;
        this.productMatchingService = productMatchingService;
        this.retailerResolverService = retailerResolverService;
    }

    @Transactional
    public List<ProductOfferResponse> persistResults(
            Long searchId,
            List<ProviderSearchResult> providerResults
    ) {

        SearchExecution execution = searchRepository.findById(searchId)
                .orElseThrow(() ->
                        new IllegalArgumentException(
                                "Search execution not found: " + searchId
                        )
                );

        List<ProviderProduct> combinedProducts =
                collectUniqueProducts(providerResults);

        Map<Long, ProductOfferResponse> persistedResponses = new LinkedHashMap<>();
        List<ProductOfferResponse> unpersistedResponses = new ArrayList<>();

        for (ProviderProduct providerProduct : combinedProducts) {

            if (!isRenderableProduct(providerProduct)) {
                continue;
            }

            Instant verifiedAt = Instant.now();

            // Quote-based B2B/vendor listings (valid direct URL, no public price) are returned
            // cleanly as unpersisted quote offers without violating ProductOffer.price NOT NULL.
            if (!hasPositivePrice(providerProduct)) {
                unpersistedResponses.add(
                        toUnpersistedResponse(providerProduct, verifiedAt)
                );
                continue;
            }

            // Resolve retailer using the dedicated retailer resolver.
            Retailer retailer = retailerResolverService.resolve(providerProduct);

            if (retailer == null) {
                unpersistedResponses.add(
                        toUnpersistedResponse(providerProduct, verifiedAt)
                );
                continue;
            }

            Product product = resolveProduct(providerProduct);

            String providerName = safeText(
                    providerProduct.providerName(),
                    "UNKNOWN",
                    50
            );

            String retailerProductId =
                    buildRetailerProductId(providerProduct);

            OfferAvailability availability =
                    resolveAvailability(providerProduct.availability());

            Optional<ProductOffer> existingOffer =
                    offerRepository.findByRetailerIdAndRetailerProductId(
                            retailer.getId(),
                            retailerProductId
                    );

            ProductOffer offer;
            boolean shouldCreateSnapshot;

            if (existingOffer.isPresent()) {

                offer = existingOffer.get();

                shouldCreateSnapshot =
                        offer.getPrice() == null
                                || offer.getPrice().compareTo(
                                providerProduct.price()
                        ) != 0;

                offer.setProduct(product);
                offer.setRetailer(retailer);
                offer.setPrice(providerProduct.price());
                offer.setMrp(providerProduct.originalPrice());
                offer.setCurrency(
                        normalizeCurrency(providerProduct.currency())
                );
                String resolvedDirectUrl = ProviderUrlUtils.resolveDirectVendorUrl(providerProduct.productUrl());
                if (resolvedDirectUrl != null) {
                    offer.setProductUrl(limit(resolvedDirectUrl, 500));
                }
                String candidateImage = ProviderUrlUtils.isUsableImageUrl(providerProduct.imageUrl())
                        ? providerProduct.imageUrl()
                        : null;
                String productFallbackImage = ProviderUrlUtils.isUsableImageUrl(product.getImageUrl())
                        ? product.getImageUrl()
                        : null;
                String resolvedImage = candidateImage != null ? candidateImage : productFallbackImage;
                if (resolvedImage != null) {
                    offer.setImageUrl(limit(resolvedImage, 1000));
                } else if (!ProviderUrlUtils.isUsableImageUrl(offer.getImageUrl())) {
                    offer.setImageUrl(null);
                }
                offer.setSourceProvider(providerName);
                offer.setDeliveryInfo(
                        limit(providerProduct.deliveryInformation(), 255)
                );
                String sanitizedStockNote = SupplierProcurementUtils.sanitizeStockNote(providerProduct.stockNote());
                if (hasText(sanitizedStockNote)) {
                    offer.setStockNote(limit(sanitizedStockNote, 120));
                } else if (SupplierProcurementUtils.sanitizeStockNote(offer.getStockNote()) == null) {
                    offer.setStockNote(null);
                }

                // Preserve known availability if the new result is UNKNOWN.
                if (availability != OfferAvailability.UNKNOWN) {
                    offer.setAvailability(availability);
                }

                offer.setLastVerifiedAt(verifiedAt);

            } else {

                offer = new ProductOffer();

                offer.setProduct(product);
                offer.setRetailer(retailer);
                offer.setRetailerProductId(retailerProductId);
                offer.setPrice(providerProduct.price());
                offer.setMrp(providerProduct.originalPrice());
                offer.setCurrency(
                        normalizeCurrency(providerProduct.currency())
                );
                String resolvedDirectUrl = ProviderUrlUtils.resolveDirectVendorUrl(providerProduct.productUrl());
                if (resolvedDirectUrl != null) {
                    offer.setProductUrl(limit(resolvedDirectUrl, 500));
                }
                String candidateImage = ProviderUrlUtils.isUsableImageUrl(providerProduct.imageUrl())
                        ? providerProduct.imageUrl()
                        : null;
                String productFallbackImage = ProviderUrlUtils.isUsableImageUrl(product.getImageUrl())
                        ? product.getImageUrl()
                        : null;
                String resolvedImage = candidateImage != null ? candidateImage : productFallbackImage;
                if (resolvedImage != null) {
                    offer.setImageUrl(limit(resolvedImage, 1000));
                } else if (!ProviderUrlUtils.isUsableImageUrl(offer.getImageUrl())) {
                    offer.setImageUrl(null);
                }
                offer.setSourceProvider(providerName);
                offer.setDeliveryInfo(
                        limit(providerProduct.deliveryInformation(), 255)
                );
                offer.setStockNote(limit(SupplierProcurementUtils.sanitizeStockNote(providerProduct.stockNote()), 120));
                offer.setAvailability(availability);
                offer.setLastVerifiedAt(verifiedAt);

                shouldCreateSnapshot = true;
            }

            offer = offerRepository.save(offer);

            if (shouldCreateSnapshot) {

                PriceSnapshot snapshot = new PriceSnapshot();

                snapshot.setOffer(offer);
                snapshot.setPrice(offer.getPrice());
                snapshot.setCurrency(offer.getCurrency());

                snapshotRepository.save(snapshot);
            }

            persistedResponses.put(offer.getId(), toResponse(offer));
        }

        List<ProductOfferResponse> responses = new ArrayList<>(persistedResponses.values());
        responses.addAll(unpersistedResponses);

        log.info(
                "Persistence summary for searchId={}: uniqueCandidates={}, persistedOffers={}, unpersistedOffers={}",
                searchId,
                combinedProducts.size(),
                persistedResponses.size(),
                unpersistedResponses.size()
        );

        updateSearchStatus(execution, providerResults, responses.size());

        return responses;
    }

    private List<ProviderProduct> collectUniqueProducts(
            List<ProviderSearchResult> providerResults
    ) {

        Map<String, ProviderProduct> uniqueProducts =
                new LinkedHashMap<>();

        if (providerResults == null) {
            return new ArrayList<>();
        }

        for (ProviderSearchResult result : providerResults) {

            if (result == null
                    || !result.successful()
                    || result.products() == null) {
                continue;
            }

            for (ProviderProduct product : result.products()) {

                if (!isRenderableProduct(product)) {
                    continue;
                }

                String priceKey = hasPositivePrice(product)
                        ? product.price().stripTrailingZeros().toPlainString()
                        : "QUOTE";

                String key = normalize(product.productTitle())
                        + "|" + normalize(product.merchantName())
                        + "|" + priceKey
                        + "|" + normalize(product.currency());

                uniqueProducts.merge(
                        key,
                        product,
                        (existing, candidate) -> {

                            boolean existingDirect = isDirectUrl(existing.productUrl());
                            boolean candidateDirect = isDirectUrl(candidate.productUrl());
                            if (!existingDirect && candidateDirect) {
                                return candidate;
                            }
                            if (existingDirect && !candidateDirect) {
                                return existing;
                            }

                            boolean existingKnown =
                                    resolveAvailability(existing.availability())
                                            != OfferAvailability.UNKNOWN;

                            boolean candidateKnown =
                                    resolveAvailability(candidate.availability())
                                            != OfferAvailability.UNKNOWN;

                            if (!existingKnown && candidateKnown) {
                                return candidate;
                            }

                            if (!hasText(existing.imageUrl()) && hasText(candidate.imageUrl())) {
                                return candidate;
                            }

                            if (!hasText(existing.description()) && hasText(candidate.description())) {
                                return candidate;
                            }

                            return existing;
                        }
                );
            }
        }

        return new ArrayList<>(uniqueProducts.values());
    }

    private Product resolveProduct(ProviderProduct providerProduct) {

        String productName = safeText(
                providerProduct.productTitle(),
                "Unknown product",
                300
        );

        Optional<Product> matchingProduct =
                productMatchingService.findMatchingProduct(productName);

        if (matchingProduct.isPresent()) {

            Product product = matchingProduct.get();
            boolean updated = false;

            if (!hasText(product.getImageUrl())
                    && hasText(providerProduct.imageUrl())) {

                product.setImageUrl(
                        limit(providerProduct.imageUrl(), 1000)
                );
                updated = true;
            }

            if (!hasText(product.getDescription())
                    && hasText(providerProduct.description())) {

                product.setDescription(
                        limit(providerProduct.description(), 1000)
                );
                updated = true;
            }

            if (!hasText(product.getSpecifications())
                    && providerProduct.specifications() != null
                    && !providerProduct.specifications().isEmpty()) {

                product.setSpecifications(
                        limit(encodeSpecifications(providerProduct.specifications()), 2000)
                );
                updated = true;
            }

            return updated ? productRepository.save(product) : product;
        }

        Product product = new Product();

        product.setName(productName);
        product.setImageUrl(
                limit(providerProduct.imageUrl(), 1000)
        );
        product.setDescription(
                limit(providerProduct.description(), 1000)
        );
        if (providerProduct.specifications() != null && !providerProduct.specifications().isEmpty()) {
            product.setSpecifications(
                    limit(encodeSpecifications(providerProduct.specifications()), 2000)
            );
        }

        return productRepository.save(product);
    }

    private String buildRetailerProductId(ProviderProduct product) {

        /*
         * Provider IDs are excluded because the same product may
         * arrive through different shopping providers.
         *
         * Price is excluded so price changes update the same offer.
         * Multi-seller B2B supplier directories distinguish individual seller listings by URL path.
         */
        String normalizedTitle = normalize(product.productTitle());
        if (SupplierProcurementUtils.isWholesaleSupplier(
                product.merchantName(),
                product.productUrl(),
                product.productTitle(),
                product.description(),
                product.stockNote()
        ) && hasText(product.productUrl())) {
            try {
                java.net.URI uri = java.net.URI.create(product.productUrl().trim());
                String path = uri.getPath();
                if (hasText(path) && !path.equals("/")) {
                    return "supplier:" + sha256(normalizedTitle + "|" + path.toLowerCase(Locale.ROOT));
                }
            } catch (IllegalArgumentException ignored) {
                // Fall back to normalized title key
            }
        }

        return "title:" + sha256(normalizedTitle);
    }

    private String sha256(String value) {

        try {
            MessageDigest digest =
                    MessageDigest.getInstance("SHA-256");

            byte[] hash = digest.digest(
                    value.getBytes(StandardCharsets.UTF_8)
            );

            StringBuilder result = new StringBuilder();

            for (byte b : hash) {
                result.append(
                        String.format("%02x", b & 0xff)
                );
            }

            return result.toString();

        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(
                    "SHA-256 algorithm is unavailable.",
                    exception
            );
        }
    }

    private void updateSearchStatus(
            SearchExecution execution,
            List<ProviderSearchResult> providerResults,
            int resultCount
    ) {

        List<ProviderSearchResult> results =
                providerResults == null
                        ? List.of()
                        : providerResults;

        long successfulProviders = results.stream()
                .filter(Objects::nonNull)
                .filter(ProviderSearchResult::successful)
                .count();

        if (successfulProviders == 0) {
            execution.setStatus(SearchStatus.FAILED);
        } else if (successfulProviders == results.size()) {
            execution.setStatus(SearchStatus.COMPLETED);
        } else {
            execution.setStatus(SearchStatus.PARTIAL);
        }

        execution.setResultCount(resultCount);
        execution.setCompletedAt(Instant.now());

        searchRepository.save(execution);
    }

    private boolean isValidProduct(ProviderProduct product) {
        return isRenderableProduct(product) && hasPositivePrice(product);
    }

    private boolean isRenderableProduct(ProviderProduct product) {
        return product != null
                && hasText(product.productTitle())
                && hasText(product.merchantName())
                && isDirectUrl(product.productUrl());
    }

    private boolean hasPositivePrice(ProviderProduct product) {
        return product.price() != null
                && product.price().compareTo(BigDecimal.ZERO) > 0;
    }

    private OfferAvailability resolveAvailability(
            OfferAvailability availability
    ) {
        return availability == null
                ? OfferAvailability.UNKNOWN
                : availability;
    }

    private String normalizeCurrency(String currency) {

        if (!hasText(currency)) {
            return "INR";
        }

        String value = currency.trim().toUpperCase(Locale.ROOT);

        return value.length() == 3 ? value : "INR";
    }

    private String normalize(String value) {

        if (value == null) {
            return "";
        }

        return value.trim()
                .toLowerCase(Locale.ROOT)
                .replaceAll("\\s+", " ");
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private boolean isDirectUrl(String url) {
        return ProviderUrlUtils.isDirectVendorUrl(url);
    }

    private String safeText(
            String value,
            String fallback,
            int maxLength
    ) {

        if (!hasText(value)) {
            return fallback;
        }

        return limit(value.trim(), maxLength);
    }

    private String limit(String value, int maxLength) {

        if (value == null) {
            return null;
        }

        return value.length() <= maxLength
                ? value
                : value.substring(0, maxLength);
    }

    private ProductOfferResponse toResponse(ProductOffer offer) {
        String title = offer.getProduct().getName();
        String description = offer.getProduct().getDescription();
        String retailer = offer.getRetailer().getName();
        String productUrl = offer.getProductUrl();
        String stockNote = SupplierProcurementUtils.sanitizeStockNote(offer.getStockNote());

        boolean wholesaleSupplier = SupplierProcurementUtils.isWholesaleSupplier(
                retailer, productUrl, title, description, stockNote
        );
        Integer minimumOrderQty = wholesaleSupplier
                ? SupplierProcurementUtils.extractMinimumOrderQty(stockNote, title, description)
                : null;

        String offerImage = ProviderUrlUtils.isUsableImageUrl(offer.getImageUrl())
                ? offer.getImageUrl()
                : null;
        String productImage = ProviderUrlUtils.isUsableImageUrl(offer.getProduct().getImageUrl())
                ? offer.getProduct().getImageUrl()
                : null;
        String imageUrl = offerImage != null ? offerImage : productImage;

        return new ProductOfferResponse(
                offer.getId(),
                title,
                description,
                retailer,
                offer.getPrice(),
                offer.getMrp(),
                offer.getCurrency(),
                productUrl,
                imageUrl,
                offer.getAvailability(),
                stockNote,
                offer.getDeliveryInfo(),
                decodeSpecifications(offer.getProduct().getSpecifications()),
                offer.getSourceProvider(),
                offer.getLastVerifiedAt(),
                wholesaleSupplier,
                minimumOrderQty
        );
    }

    private ProductOfferResponse toUnpersistedResponse(
            ProviderProduct product,
            Instant verifiedAt
    ) {
        String title = limit(product.productTitle(), 300);
        String description = limit(product.description(), 1000);
        String retailer = limit(product.merchantName(), 150);
        String productUrl = limit(product.productUrl(), 500);
        String stockNote = limit(SupplierProcurementUtils.sanitizeStockNote(product.stockNote()), 120);

        boolean wholesaleSupplier = SupplierProcurementUtils.isWholesaleSupplier(
                retailer, productUrl, title, description, stockNote
        );
        Integer minimumOrderQty = wholesaleSupplier
                ? SupplierProcurementUtils.extractMinimumOrderQty(stockNote, title, description)
                : null;

        return new ProductOfferResponse(
                null,
                title,
                description,
                retailer,
                product.price(),
                product.originalPrice(),
                normalizeCurrency(product.currency()),
                productUrl,
                limit(product.imageUrl(), 1000),
                resolveAvailability(product.availability()),
                stockNote,
                limit(product.deliveryInformation(), 255),
                product.specifications() == null ? Map.of() : product.specifications(),
                safeText(product.providerName(), "UNKNOWN", 50),
                verifiedAt,
                wholesaleSupplier,
                minimumOrderQty
        );
    }

    private String encodeSpecifications(Map<String, String> specs) {
        if (specs == null || specs.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> entry : specs.entrySet()) {
            String key = entry.getKey() == null ? "" : entry.getKey().replace('\n', ' ').replace('\t', ' ').trim();
            String val = entry.getValue() == null ? "" : entry.getValue().replace('\n', ' ').replace('\t', ' ').trim();
            if (!key.isEmpty() && !val.isEmpty()) {
                if (!sb.isEmpty()) {
                    sb.append('\n');
                }
                sb.append(key).append('\t').append(val);
            }
        }
        return sb.isEmpty() ? null : sb.toString();
    }

    private Map<String, String> decodeSpecifications(String encoded) {
        if (!hasText(encoded)) {
            return Map.of();
        }
        Map<String, String> specs = new LinkedHashMap<>();
        for (String line : encoded.split("\n")) {
            int sep = line.indexOf('\t');
            if (sep > 0 && sep + 1 < line.length()) {
                specs.put(line.substring(0, sep), line.substring(sep + 1));
            }
        }
        return specs.isEmpty() ? Map.of() : Map.copyOf(specs);
    }
}
