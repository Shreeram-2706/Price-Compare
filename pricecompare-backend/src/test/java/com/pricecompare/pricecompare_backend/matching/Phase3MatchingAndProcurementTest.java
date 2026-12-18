package com.pricecompare.pricecompare_backend.matching;

import com.pricecompare.pricecompare_backend.dto.request.SearchRequest;
import com.pricecompare.pricecompare_backend.dto.response.ProcurementSummaryResponse;
import com.pricecompare.pricecompare_backend.dto.response.ProductOfferResponse;
import com.pricecompare.pricecompare_backend.enums.OfferAvailability;
import com.pricecompare.pricecompare_backend.enums.SortOption;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderProduct;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class Phase3MatchingAndProcurementTest {

    private final SpecificationNormalizer normalizer = new SpecificationNormalizer();
    private final SpecificationExtractorService extractor = new SpecificationExtractorService(normalizer);
    private final WeightedProductMatcherService matcher = new WeightedProductMatcherService(extractor, normalizer);
    private final VendorDataNormalizer vendorNormalizer = new VendorDataNormalizer();
    private final ProcurementComparisonService procurementService = new ProcurementComparisonService();

    @Test
    void normalizesGsmVariationsAndDistinguishesQuantitiesAndPrices() {
        ExtractedSpecification g1 = normalizer.normalize("Paper Weight", "80 g/m²", "SCRAPED_SPEC");
        ExtractedSpecification g2 = normalizer.normalize("GSM", "80 grams per square metre", "DESCRIPTION");
        ExtractedSpecification g3 = normalizer.normalize("gsm", "80 GSM", "TITLE");

        assertNotNull(g1);
        assertNotNull(g2);
        assertNotNull(g3);
        assertEquals("gsm", g1.canonicalKey());
        assertEquals("80 GSM", g1.normalizedValue());
        assertEquals("80 GSM", g2.normalizedValue());
        assertEquals("80 GSM", g3.normalizedValue());
        assertEquals("80 g/m²", g1.originalValue());
        assertEquals("SCRAPED_SPEC", g1.source());

        ProviderProduct product = new ProviderProduct(
                "JK Copier A4 Paper 80 g/m² (500 Sheets, Pack of 1)",
                "IndiaMART - Shree Paper Mart",
                "indiamart.com",
                "IM-1",
                new BigDecimal("250.00"),
                null,
                "INR",
                "https://www.indiamart.com/proddetail/jk-a4-80gsm.html",
                null,
                "Mumbai",
                "IndiaMART",
                OfferAvailability.IN_STOCK,
                "Bright white virgin pulp A4 paper",
                "MOQ: 5",
                Map.of("Dimensions", "210 x 297 mm")
        );

        NormalizedProductSpecs specs = extractor.extractFromProduct(product, 10);
        assertEquals("80 GSM", specs.get("gsm").normalizedValue());
        assertEquals("A4", specs.get("size").normalizedValue());
        assertEquals("JK", specs.get("brand").normalizedValue());
        assertEquals(500, specs.productQuantity());
        assertEquals(1, specs.packageQuantity());
        assertEquals(new BigDecimal("0.5000"), specs.unitPrice());
        assertEquals(new BigDecimal("2500.00"), specs.totalPrice());
        assertEquals("210 x 297 mm", specs.get("dimensions").normalizedValue());
    }

    @Test
    void classifiesExactCompatibleAndIncompatibleWithExplainability() {
        SearchRequest request = new SearchRequest(
                "A4 paper 80 GSM",
                SortOption.PRICE_LOW_TO_HIGH,
                true,
                10,
                "Mumbai",
                null,
                Map.of("Color", "White")
        );

        ProductOfferResponse exactOffer = new ProductOfferResponse(
                1L,
                "TNPL A4 Copier Paper 80 grams per square metre White",
                "500 sheets ream",
                "CRAFTHOUSE GLOBAL PRIVATE LIMITED",
                new BigDecimal("240"),
                null,
                "INR",
                "https://www.snapdeal.com/product/tnpl-a4/1",
                null,
                OfferAvailability.IN_STOCK,
                null,
                "Free Delivery",
                Map.of("Seller", "CRAFTHOUSE GLOBAL PRIVATE LIMITED"),
                "Snapdeal",
                Instant.now(),
                false,
                1
        );

        ProductOfferResponse partialOfferMissingColor = new ProductOfferResponse(
                2L,
                "Bilt A4 Copier Paper 80 g/m²",
                null,
                "UNKNOWN",
                new BigDecimal("230"),
                null,
                "INR",
                "https://www.flipkart.com/bilt-a4/p/2",
                null,
                OfferAvailability.IN_STOCK,
                null,
                null,
                Map.of(),
                "Flipkart",
                Instant.now(),
                false,
                null
        );

        ProductOfferResponse conflictingOffer = new ProductOfferResponse(
                3L,
                "Bilt A4 Copier Paper 70 GSM White",
                null,
                "Moglix",
                new BigDecimal("210"),
                null,
                "INR",
                "https://www.moglix.com/bilt-70gsm/mp/3",
                null,
                OfferAvailability.IN_STOCK,
                null,
                null,
                Map.of(),
                "Moglix",
                Instant.now(),
                false,
                null
        );

        OfferMatchEvaluation exactEval = matcher.evaluateOffer(exactOffer, vendorNormalizer.normalize(exactOffer), request);
        OfferMatchEvaluation partialEval = matcher.evaluateOffer(partialOfferMissingColor, vendorNormalizer.normalize(partialOfferMissingColor), request);
        OfferMatchEvaluation conflictEval = matcher.evaluateOffer(conflictingOffer, vendorNormalizer.normalize(conflictingOffer), request);

        assertEquals(MatchClassification.EXACT_MATCH, exactEval.classification());
        assertEquals(100.0, exactEval.matchScore());
        assertTrue(exactEval.missingSpecs().isEmpty());
        assertTrue(exactEval.conflictingSpecs().isEmpty());

        assertEquals(MatchClassification.COMPATIBLE_ALTERNATIVE, partialEval.classification());
        assertTrue(partialEval.missingSpecs().contains("color"));
        assertTrue(partialEval.conflictingSpecs().isEmpty());

        assertEquals(MatchClassification.INCOMPATIBLE, conflictEval.classification());
        assertTrue(conflictEval.conflictingSpecs().contains("gsm"));
    }

    @Test
    void separatesMarketplaceFromSellerPreservesUnknownAndComputesProcurementPlans() {
        ProductOfferResponse flipkartUnknown = new ProductOfferResponse(
                10L,
                "JK A4 Paper 80 GSM White",
                null,
                "Flipkart",
                new BigDecimal("260"),
                null,
                "INR",
                "https://www.flipkart.com/jk-a4/p/10",
                null,
                OfferAvailability.IN_STOCK,
                null,
                null,
                Map.of(),
                "Flipkart",
                Instant.now(),
                false,
                null
        );
        NormalizedVendorData normFk = vendorNormalizer.normalize(flipkartUnknown);
        assertEquals("Flipkart", normFk.marketplaceName());
        assertEquals("UNKNOWN", normFk.actualSellerName(), "Marketplace name must not be used as individual seller");
        assertNull(normFk.shippingCost(), "Shipping cost must not be fabricated when absent");

        ProductOfferResponse indiamartSeller = new ProductOfferResponse(
                11L,
                "TNPL A4 Paper 80 GSM White",
                null,
                "IndiaMART - Apex Paper Suppliers",
                new BigDecimal("235"),
                null,
                "INR",
                "https://www.indiamart.com/proddetail/tnpl-11.html",
                null,
                OfferAvailability.IN_STOCK,
                "MOQ: 5",
                "Free Delivery",
                Map.of("Seller", "Apex Paper Suppliers"),
                "IndiaMART",
                Instant.now(),
                true,
                5
        );
        NormalizedVendorData normIm = vendorNormalizer.normalize(indiamartSeller);
        assertEquals("IndiaMART", normIm.marketplaceName());
        assertEquals("Apex Paper Suppliers", normIm.actualSellerName());
        assertEquals(BigDecimal.ZERO, normIm.shippingCost());

        SearchRequest req = new SearchRequest("A4 paper 80 GSM White", SortOption.PRICE_LOW_TO_HIGH, true, 10, null, null, Map.of());
        List<OfferMatchEvaluation> evals = List.of(
                matcher.evaluateOffer(flipkartUnknown, normFk, req),
                matcher.evaluateOffer(indiamartSeller, normIm, req)
        );

        ProcurementSummaryResponse summary = procurementService.buildSummary(evals, 10);
        assertEquals(2, summary.exactMatchCount());
        assertEquals(0, summary.incompatibleCount());
        assertNotNull(summary.singleVendorOption());
        assertEquals("Apex Paper Suppliers", summary.singleVendorOption().sellerName());
        assertEquals(new BigDecimal("2350"), summary.singleVendorOption().totalCost());

        assertNotNull(summary.multiVendorPlan());
        assertEquals(10, summary.multiVendorPlan().totalAllocatedQuantity());
        assertEquals(2, summary.multiVendorPlan().allocations().size());
        assertFalse(summary.multiVendorPlan().costVerified(), "costVerified must be false when shipping/tax are unknown");
        assertFalse(summary.singleVendorOption().costVerified(), "costVerified must be false when tax is unknown");
    }

    @Test
    void handlesCartonsBundlesReamsAndRejectsAmbiguousConversions() {
        ExtractedSpecification carton = normalizer.normalize("Pack Size", "2 cartons", "TITLE");
        ExtractedSpecification bundle = normalizer.normalize("Pack Size", "5 bundles", "TITLE");
        ExtractedSpecification ream = normalizer.normalize("Pack Size", "3 reams", "TITLE");

        assertNotNull(carton);
        assertEquals("CARTON", carton.unit());
        assertEquals(2.0, carton.numericValue());

        assertNotNull(bundle);
        assertEquals("BUNDLE", bundle.unit());
        assertEquals(5.0, bundle.numericValue());

        assertNotNull(ream);
        assertEquals("REAM", ream.unit());
        assertEquals(3.0, ream.numericValue());

        ProviderProduct ambiguous = new ProviderProduct(
                "A4 Paper 80 GSM (500 Sheets, 2 Cartons and 5 Reams)",
                "Vendor A",
                "example.com",
                "A-1",
                new BigDecimal("1000.00"),
                null,
                "INR",
                "https://example.com/p/1",
                null,
                null,
                "Vendor A",
                OfferAvailability.IN_STOCK,
                null,
                null,
                Map.of()
        );
        NormalizedProductSpecs specs = extractor.extractFromProduct(ambiguous, 1);
        // Must NOT multiply sheets * cartons when carton & ream both appear ambiguously
        assertEquals(new BigDecimal("2.0000"), specs.unitPrice());
    }

    @Test
    void verifiesShippingTaxInclusiveAndStockMoqConstraints() {
        SearchRequest req = new SearchRequest("A4 paper 80 GSM", SortOption.PRICE_LOW_TO_HIGH, true, 10, null, null, Map.of());

        // Seller 1: Cheaper, free delivery, tax-inclusive, but only 4 in stock!
        ProductOfferResponse limitedStockSeller = new ProductOfferResponse(
                20L, "JK A4 Paper 80 GSM", null, "Seller Alpha",
                new BigDecimal("200"), null, "INR", "https://example.com/1", null,
                OfferAvailability.LIMITED_STOCK, "Only 4 left in stock", "Free Delivery",
                Map.of("Seller", "Seller Alpha", "Tax", "Inclusive of all taxes"),
                "Snapdeal", Instant.now(), false, 1
        );
        // Seller 2: Explicit shipping 50, explicit GST 120, MOQ 2, unlimited stock
        ProductOfferResponse fullStockSeller = new ProductOfferResponse(
                21L, "TNPL A4 Paper 80 GSM", null, "Seller Beta",
                new BigDecimal("220"), null, "INR", "https://example.com/2", null,
                OfferAvailability.IN_STOCK, null, "Shipping: ₹50",
                Map.of("Seller", "Seller Beta", "GST Amount", "120"),
                "Snapdeal", Instant.now(), false, 2
        );
        // Seller 3: Missing price must be excluded from costed plans
        ProductOfferResponse missingPriceSeller = new ProductOfferResponse(
                22L, "Bilt A4 Paper 80 GSM", null, "Seller Gamma",
                null, null, "INR", "https://example.com/3", null,
                OfferAvailability.IN_STOCK, null, null,
                Map.of("Seller", "Seller Gamma"),
                "IndiaMART", Instant.now(), true, 1
        );

        NormalizedVendorData v1 = vendorNormalizer.normalize(limitedStockSeller);
        NormalizedVendorData v2 = vendorNormalizer.normalize(fullStockSeller);
        NormalizedVendorData v3 = vendorNormalizer.normalize(missingPriceSeller);

        assertEquals(BigDecimal.ZERO, v1.shippingCost());
        assertTrue(v1.taxInclusive());
        assertEquals(4, v1.availableStock());

        assertEquals(new BigDecimal("50"), v2.shippingCost());
        assertEquals(new BigDecimal("120"), v2.taxAmount());
        assertFalse(v2.taxInclusive());

        ProcurementSummaryResponse summary = procurementService.buildSummary(List.of(
                matcher.evaluateOffer(limitedStockSeller, v1, req),
                matcher.evaluateOffer(fullStockSeller, v2, req),
                matcher.evaluateOffer(missingPriceSeller, v3, req)
        ), 10);

        // Single vendor cannot use Seller Alpha (only 4 in stock < 10), must pick Seller Beta
        assertNotNull(summary.singleVendorOption());
        assertEquals("Seller Beta", summary.singleVendorOption().sellerName());
        assertEquals(new BigDecimal("2200"), summary.singleVendorOption().productSubtotal());
        assertEquals(new BigDecimal("50"), summary.singleVendorOption().shippingCost());
        assertEquals(new BigDecimal("120"), summary.singleVendorOption().taxAmount());
        assertEquals(new BigDecimal("2370"), summary.singleVendorOption().totalCost());
        assertTrue(summary.singleVendorOption().costVerified());

        // Multi-vendor takes max 4 from Seller Alpha (800) + remaining 6 from Seller Beta (6*220 + 50 + 120 = 1490) = 2290
        assertNotNull(summary.multiVendorPlan());
        assertEquals(10, summary.multiVendorPlan().totalAllocatedQuantity());
        assertEquals(2, summary.multiVendorPlan().allocations().size());
        assertEquals(4, summary.multiVendorPlan().allocations().get(0).allocatedQuantity());
        assertEquals(6, summary.multiVendorPlan().allocations().get(1).allocatedQuantity());
        assertEquals(new BigDecimal("2120"), summary.multiVendorPlan().productSubtotal());
        assertEquals(new BigDecimal("50"), summary.multiVendorPlan().shippingCost());
        assertEquals(new BigDecimal("120"), summary.multiVendorPlan().taxAmount());
        assertEquals(new BigDecimal("2290"), summary.multiVendorPlan().totalCost());
        assertTrue(summary.multiVendorPlan().costVerified());
        assertTrue(summary.multiVendorPlan().notes().contains("saves 80"));
    }

    @Test
    void contextAwarePaperSizeNormalizationPreventsFalseCodeMatchesAndGuardsSavings() {
        ProviderProduct spacedA4Paper = new ProviderProduct(
                "Talukdar Lifestyle 100 pcs UNRULED A 4 80 gsm Original Paper",
                "UNKNOWN", "flipkart.com", "FK-1", new BigDecimal("133"), null, "INR",
                "https://www.flipkart.com/talukdar/p/1", null, null, "Flipkart",
                OfferAvailability.IN_STOCK, null, null, Map.of()
        );
        NormalizedProductSpecs paperSpecs = extractor.extractFromProduct(spacedA4Paper, 1);
        assertNotNull(paperSpecs.get("size"), "Spaced 'A 4' with paper context must normalize to A4");
        assertEquals("A4", paperSpecs.get("size").normalizedValue());

        ProviderProduct unrelatedProductCode = new ProviderProduct(
                "Generic Model A 4 Port USB 3.0 Hub Aluminum",
                "UNKNOWN", "amazon.in", "AMZ-1", new BigDecimal("499"), null, "INR",
                "https://www.amazon.in/dp/B0HUB", null, null, "Amazon India",
                OfferAvailability.IN_STOCK, null, null, Map.of()
        );
        NormalizedProductSpecs hubSpecs = extractor.extractFromProduct(unrelatedProductCode, 1);
        assertNull(hubSpecs.get("size"), "'A 4 Port USB Hub' without paper context must NOT normalize to A4 paper size");

        // Verify missing mandatory spec prevents EXACT_MATCH and unverified costs suppress savings claim
        SearchRequest req = new SearchRequest("A4 paper 80 GSM", SortOption.PRICE_LOW_TO_HIGH, true, 5, null, null,
                Map.of("Material", "Virgin Pulp"));
        ProductOfferResponse missingMaterialOffer = new ProductOfferResponse(
                30L, "JK Copier A4 Paper 80 GSM", null, "UNKNOWN",
                new BigDecimal("250"), null, "INR", "https://example.com/p/30", null,
                OfferAvailability.IN_STOCK, null, null, Map.of(), "Flipkart", Instant.now(), false, 1
        );
        OfferMatchEvaluation eval = matcher.evaluateOffer(missingMaterialOffer, vendorNormalizer.normalize(missingMaterialOffer), req);
        assertEquals(MatchClassification.COMPATIBLE_ALTERNATIVE, eval.classification());
        assertTrue(eval.missingSpecs().contains("material"));

        ProcurementSummaryResponse unverifiedSummary = procurementService.buildSummary(List.of(eval), 5);
        assertNotNull(unverifiedSummary.singleVendorOption());
        assertFalse(unverifiedSummary.singleVendorOption().costVerified());
        assertNull(unverifiedSummary.singleVendorOption().shippingCost());
        assertNull(unverifiedSummary.singleVendorOption().taxAmount());
        assertTrue(unverifiedSummary.multiVendorPlan().notes().contains("savings unverified"));
    }
}
