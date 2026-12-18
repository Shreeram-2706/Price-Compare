package com.pricecompare.pricecompare_backend.service;

import com.pricecompare.pricecompare_backend.adapters.VendorSourceAdapter;
import com.pricecompare.pricecompare_backend.discovery.DiscoveryOrchestrator;
import com.pricecompare.pricecompare_backend.discovery.DiscoveryRequest;
import com.pricecompare.pricecompare_backend.discovery.DiscoveryResult;
import com.pricecompare.pricecompare_backend.discovery.VendorSourceRegistry;
import com.pricecompare.pricecompare_backend.entity.Product;
import com.pricecompare.pricecompare_backend.enums.OfferAvailability;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderProduct;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderSearchResult;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderUrlUtils;
import com.pricecompare.pricecompare_backend.repository.ProductRepository;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import tools.jackson.databind.ObjectMapper;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SearchPipelineServicesTest {

    @Test
    void relevanceServiceKeepsRetailerTitlesWithoutGenericMobilePhoneWords() {
        SearchRelevanceService service = new SearchRelevanceService();

        List<ProviderProduct> products = List.of(
                product("Vivo T2x 5G (Aurora Gold, 128 GB) (6 GB RAM)", "Flipkart"),
                product("vivo T2x 5G 128GB 4GB RAM Marine Blue vivo", "Amazon India"),
                product("Vivo T2x 5G Back Cover Silicone Case", "Meesho"),
                product("Vivo T2x 5G Tempered Glass Screen Protector", "Snapdeal")
        );

        ProviderSearchResult input = new ProviderSearchResult(
                "DISCOVERY",
                "Vivo T2x 5G Mobile Phone",
                products,
                Instant.now(),
                true,
                null
        );

        List<ProviderSearchResult> filtered =
                service.filterRelevantResults("Vivo T2x 5G Mobile Phone", List.of(input));

        assertEquals(1, filtered.size());
        assertEquals(2, filtered.get(0).products().size());
    }

    @Test
    void relevanceServiceDoesNotRejectGeneralProductsContainingGlassDisplayOrBattery() {
        SearchRelevanceService service = new SearchRelevanceService();

        ProviderSearchResult bottleResult = new ProviderSearchResult(
                "DISCOVERY",
                "Milton Bottle",
                List.of(
                        product("Milton Glass Water Bottle 1000 ml", "Amazon India"),
                        product("Milton Thermosteel Flask 1000 ml", "Flipkart")
                ),
                Instant.now(),
                true,
                null
        );

        ProviderSearchResult laptopResult = new ProviderSearchResult(
                "DISCOVERY",
                "HP Laptop",
                List.of(
                        product("HP 15s Laptop FHD Display 12hr Battery", "Croma"),
                        product("HP Laptop Cover Sleeve Bag", "Flipkart")
                ),
                Instant.now(),
                true,
                null
        );

        assertEquals(2, service.filterRelevantResults("Milton Bottle", List.of(bottleResult)).get(0).products().size());
        assertEquals(1, service.filterRelevantResults("HP Laptop", List.of(laptopResult)).get(0).products().size());

        ProviderSearchResult iphoneResult = new ProviderSearchResult(
                "DISCOVERY",
                "Iphone 17 ProMax",
                List.of(
                        product("Apple iPhone 17 Pro Max (256 GB) - Natural Titanium", "Flipkart"),
                        product("Apple iPhone 17 Pro Max Back Cover", "Meesho")
                ),
                Instant.now(),
                true,
                null
        );
        assertEquals(1, service.filterRelevantResults("Iphone 17 ProMax", List.of(iphoneResult)).get(0).products().size());
    }

    @Test
    void directPageEnrichmentExtractsSchemaOrgInStockAvailability() {
        DirectPageEnrichmentService enricher =
                new DirectPageEnrichmentService(new ObjectMapper(), true);

        String html = """
                <html>
                  <head>
                    <script type="application/ld+json">
                      {
                        "@context": "https://schema.org",
                        "@type": "Product",
                        "name": "Vivo T2x 5G",
                        "description": "6.58 inch FHD+ Display, 50MP Rear Camera, 5000mAh Battery",
                        "offers": {
                          "@type": "Offer",
                          "price": "11999",
                          "highPrice": "15999",
                          "availability": "https://schema.org/InStock"
                        }
                      }
                    </script>
                  </head>
                </html>
                """;

        ProviderProduct enriched = enricher.extractMetadata(
                product("Vivo T2x 5G", "Croma"),
                html
        );

        assertEquals(OfferAvailability.IN_STOCK, enriched.availability());
        assertEquals(new BigDecimal("15999"), enriched.originalPrice());
        assertEquals("6.58 inch FHD+ Display, 50MP Rear Camera, 5000mAh Battery", enriched.description());
    }

    @Test
    void queryCleaningNormalizesJoinedProMaxAndNoisyPunctuation() {
        QueryCleaningService cleaner = new QueryCleaningService();

        assertEquals("Iphone 17 Pro Max", cleaner.cleanForSearch("  Iphone 17 ProMax!!  "));
        assertEquals("Vivo T2x 5G 128gb", cleaner.cleanForSearch("Vivo   T2x 5G 128 gb"));
        assertEquals("Dell Inspiron 15 1500 Laptop", cleaner.cleanForSearch("Dell Inspiration 15 1500 Laptop"));
    }

    @Test
    void relevanceServiceHandlesUnclearOrMisspelledLaptopQuery() {
        SearchRelevanceService service = new SearchRelevanceService();

        ProviderSearchResult dellResult = new ProviderSearchResult(
                "DISCOVERY",
                "Dell Inspiration 15 1500 Laptop",
                List.of(
                        product("Dell Inspiron 15 3520 Laptop, Intel Core i5-1235U, 16GB RAM", "Amazon India"),
                        product("Dell Inspiron 15 Laptop Back Cover Bag", "Flipkart")
                ),
                Instant.now(),
                true,
                null
        );

        assertEquals(
                1,
                service.filterRelevantResults("Dell Inspiration 15 1500 Laptop", List.of(dellResult))
                        .get(0).products().size()
        );
    }

    @Test
    void relevanceServiceKeepsIndianWholesaleVendorsAndFiltersForeignOrCrossBorderSpam() {
        SearchRelevanceService service = new SearchRelevanceService();

        ProviderSearchResult iphoneResult = new ProviderSearchResult(
                "DISCOVERY",
                "iPhone 17 Pro Max",
                List.of(
                        product("Apple iPhone 17 Pro Max 256GB", "Amazon India"),
                        product("Apple iPhone 17 Pro Max 256GB Bulk Wholesale", "IndiaMART"),
                        product("Apple iPhone 17 Pro Max (512 GB)", "isupport.eg"),
                        product("Apple iPhone 17 Pro Max - 256 GB - Silver (Verizon)", "ubuy.co.in"),
                        product("Refurbished Apple iPhone 17 Pro Max 5G", "EMI Snapmint"),
                        product("Apple iPhone 17 Pro Max 256GB Used", "Cashify"),
                        product("Apple iPhone 17 Pro Max Open Box", "ControlZ")
                ),
                Instant.now(),
                true,
                null
        );

        List<ProviderProduct> kept = service.filterRelevantResults("iPhone 17 Pro Max", List.of(iphoneResult))
                .get(0).products();
        assertEquals(2, kept.size());
        assertEquals("Amazon India", kept.get(0).merchantName());
        assertEquals("IndiaMART", kept.get(1).merchantName());
    }

    @Test
    void directPageEnrichmentExtractsMissingInrPriceFromSchemaOrg() {
        DirectPageEnrichmentService enricher =
                new DirectPageEnrichmentService(new ObjectMapper(), true);

        ProviderProduct noPriceProduct = new ProviderProduct(
                "Apple iPhone 17 Pro Max",
                "Croma",
                "croma.com",
                null,
                null,
                null,
                "INR",
                "https://www.croma.com/iphone-17-pro-max",
                null,
                null,
                "DISCOVERY",
                OfferAvailability.UNKNOWN
        );

        String html = """
                <html>
                  <head>
                    <meta property="product:price:currency" content="INR" />
                    <script type="application/ld+json">
                      {
                        "@context": "https://schema.org",
                        "@type": "Product",
                        "name": "Apple iPhone 17 Pro Max",
                        "offers": {
                          "@type": "Offer",
                          "price": "144900",
                          "priceCurrency": "INR",
                          "availability": "https://schema.org/InStock"
                        }
                      }
                    </script>
                  </head>
                </html>
                """;

        ProviderProduct enriched = enricher.extractMetadata(noPriceProduct, html);
        assertEquals(new BigDecimal("144900"), enriched.price());
        assertEquals(OfferAvailability.IN_STOCK, enriched.availability());
    }

    @Test
    void directPageEnrichmentExtractsHtmlSpecTablesAndExplicitStockCount() {
        DirectPageEnrichmentService enricher =
                new DirectPageEnrichmentService(new ObjectMapper(), true);

        String html = """
                <html>
                  <body>
                    <div>Only 54 left in stock</div>
                    <table>
                      <tr><th>Brand Name</th><td>MILTON</td></tr>
                      <tr><th>Model Name</th><td>SIPSTAR 1000,BLACK</td></tr>
                      <tr><th>Capacity</th><td>875 Milliliters</td></tr>
                      <tr><th>Material Type</th><td>Stainless Steel</td></tr>
                    </table>
                  </body>
                </html>
                """;

        ProviderProduct enriched = enricher.extractMetadata(
                product("Milton Sipstar 1000 Bottle", "Amazon India"),
                html
        );

        assertEquals("Only 54 left in stock", enriched.stockNote());
        assertEquals("MILTON", enriched.specifications().get("Brand Name"));
        assertEquals("875 Milliliters", enriched.specifications().get("Capacity"));
        assertEquals("Stainless Steel", enriched.specifications().get("Material Type"));
    }

    @Test
    void relevanceServiceRequiresExactModelCodeAndRejectsOtherPhoneModels() {
        SearchRelevanceService service = new SearchRelevanceService();

        ProviderSearchResult result = new ProviderSearchResult(
                "DISCOVERY",
                "Vivo Y28S 5G Mobile Phone",
                List.of(
                        product("vivo Y28s 5G (Vintage Red, 4GB RAM, 128GB Storage)", "93mobiles"),
                        product("Vivo Y29 5G 6GB 128GB Glacier Blue", "Sangeetha Mobiles"),
                        product("vivo T2x 5G (128 GB Storage, 4 GB RAM)", "Flipkart")
                ),
                Instant.now(),
                true,
                null
        );

        List<ProviderProduct> kept = service
                .filterRelevantResults("Vivo Y28S 5G Mobile Phone", List.of(result))
                .get(0).products();

        assertEquals(1, kept.size());
        assertEquals("93mobiles", kept.get(0).merchantName());
    }

    @Test
    void enrichmentIgnoresDeliveryFeeAsProductPriceAndDetectsNotifyMeOutOfStock() {
        assertEquals(
                new BigDecimal("1016.10"),
                ProviderUrlUtils.extractProductInrPrice(
                        "Delivery. From ₹50 — check your pincode. Price ₹1,016.10"
                )
        );
        assertEquals(
                null,
                ProviderUrlUtils.extractProductInrPrice(
                        "Portronics Harmonics Twins S16 Black ; Delivery. From ₹50 — check your pincode"
                )
        );

        DirectPageEnrichmentService enricher =
                new DirectPageEnrichmentService(new ObjectMapper(), true);

        String phonebuyHtml = """
                <html>
                  <head>
                    <script type="application/ld+json">
                      {
                        "@context": "https://schema.org",
                        "@type": "Product",
                        "name": "Portronics Harmonics Twins S16 Black POR-2228",
                        "offers": {
                          "@type": "Offer",
                          "price": "1016.10",
                          "availability": "https://schema.org/InStock"
                        }
                      }
                    </script>
                  </head>
                  <body>
                    <h1>Portronics Harmonics Twins S16 Black POR-2228</h1>
                    <div>₹1,016.1</div>
                    <div>Delivery. From ₹50 — check your pincode</div>
                    <div>Out of stock</div>
                    <button>Notify me when available</button>
                  </body>
                </html>
                """;

        ProviderProduct enriched = enricher.extractMetadata(
                new ProviderProduct(
                        "Portronics Harmonics Twins S16 Black POR-2228",
                        "Phonebuy",
                        "phonebuy.com",
                        null,
                        new BigDecimal("50"),
                        new BigDecimal("1016.10"),
                        "INR",
                        "https://phonebuy.com/products/portronics-harmonics-twins-s16",
                        null,
                        null,
                        "DISCOVERY",
                        OfferAvailability.IN_STOCK
                ),
                phonebuyHtml
        );

        assertEquals(new BigDecimal("1016.10"), enriched.price());
        assertEquals(OfferAvailability.OUT_OF_STOCK, enriched.availability());
    }

    @Test
    void directPageEnrichmentExtractsReversedOgMetaAndProtocolRelativeCdnImages() {
        DirectPageEnrichmentService enricher =
                new DirectPageEnrichmentService(new ObjectMapper(), true);

        String html = """
                <html>
                  <head>
                    <meta content="//5.imimg.com/data5/SELLER/qubo-smart-cam-500x500.jpg" property="og:image" />
                  </head>
                  <body><div>In Stock</div></body>
                </html>
                """;

        ProviderProduct enriched = enricher.extractMetadata(
                new ProviderProduct(
                        "Qubo Smart Cam 360",
                        "IndiaMART",
                        "indiamart.com",
                        null,
                        new BigDecimal("1490"),
                        null,
                        "INR",
                        "https://www.indiamart.com/proddetail/qubo-123.html",
                        null,
                        null,
                        "DISCOVERY",
                        OfferAvailability.UNKNOWN
                ),
                html
        );

        assertEquals("https://5.imimg.com/data5/SELLER/qubo-smart-cam-500x500.jpg", enriched.imageUrl());

        assertFalse(ProviderUrlUtils.isUsableImageUrl("https://m.media-amazon.com/images/G/01/transparent-pixel.gif"));
        assertTrue(ProviderUrlUtils.isUsableImageUrl("https://m.media-amazon.com/images/I/61earbuds.jpg"));
    }

    @Test
    void productMatchingPreventsMergingIncompatibleProcessorsDimensionsAndVariants() {
        Product i5Laptop = new Product();
        i5Laptop.setId(1L);
        i5Laptop.setName("Dell Inspiron 15 Laptop Intel Core i5 16GB RAM 512GB SSD 15.6 inch");

        ProductRepository repo = (ProductRepository) Proxy.newProxyInstance(
                ProductRepository.class.getClassLoader(),
                new Class<?>[]{ProductRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "findFirstByNameIgnoreCase" -> Optional.empty();
                    case "findTop100ByNameContainingIgnoreCase" -> List.of(i5Laptop);
                    default -> throw new UnsupportedOperationException(method.getName());
                }
        );

        ProductMatchingService matchingService = new ProductMatchingService(repo);

        // Incompatible processor tier (i7 vs i5) must NOT match
        assertTrue(matchingService.findMatchingProduct(
                "Dell Inspiron 15 Laptop Intel Core i7 16GB RAM 512GB SSD 15.6 inch"
        ).isEmpty());

        // Incompatible screen dimension (14 inch vs 15.6 inch) must NOT match
        assertTrue(matchingService.findMatchingProduct(
                "Dell Inspiron 15 Laptop Intel Core i5 16GB RAM 512GB SSD 14 inch"
        ).isEmpty());

        // Incompatible variant modifier (Pro vs standard) must NOT match
        assertTrue(matchingService.findMatchingProduct(
                "Dell Inspiron 15 Pro Laptop Intel Core i5 16GB RAM 512GB SSD 15.6 inch"
        ).isEmpty());

        // Exact technical variant with slightly different vendor phrasing SHOULD match
        assertTrue(matchingService.findMatchingProduct(
                "Dell Inspiron 15 Core i5 16GB RAM 512GB SSD 15.6 inch"
        ).isPresent());
    }

    @Test
    void directPageEnrichmentDistinguishesInStockOutOfStockUnknownAndCounts() {
        DirectPageEnrichmentService enricher =
                new DirectPageEnrichmentService(new ObjectMapper(), true);

        DirectPageEnrichmentService.ScrapedOfferSnapshot outOfStock = enricher.extractOfferSnapshot(
                "<html><body><h1>Vicks VapoRub</h1><div>Currently unavailable</div></body></html>"
        );
        assertEquals(OfferAvailability.OUT_OF_STOCK, outOfStock.availability());

        DirectPageEnrichmentService.ScrapedOfferSnapshot countInStock = enricher.extractOfferSnapshot(
                "<html><body><span>45 units in stock</span></body></html>"
        );
        assertEquals(OfferAvailability.IN_STOCK, countInStock.availability());
        assertEquals("45 units in stock", countInStock.stockNote());

        DirectPageEnrichmentService.ScrapedOfferSnapshot unknownStock = enricher.extractOfferSnapshot(
                "<html><body><h1>Qubo Smart Cam 360</h1><p>High resolution indoor camera</p></body></html>"
        );
        assertEquals(OfferAvailability.UNKNOWN, unknownStock.availability());

        DirectPageEnrichmentService.ScrapedOfferSnapshot ignoresCssIdTokens = enricher.extractOfferSnapshot(
                "<html><body><div>In Stock</div><span>mOQ0 mOQ8 Moq8242</span></body></html>"
        );
        assertEquals(OfferAvailability.IN_STOCK, ignoresCssIdTokens.availability());
        assertEquals(null, ignoresCssIdTokens.stockNote());
        assertFalse(SupplierProcurementUtils.isWholesaleSupplier(
                "Amazon India",
                "https://www.amazon.in/dp/B0123",
                "Noise Buds Trance",
                null,
                "mOQ8"
        ));
        assertFalse(SupplierProcurementUtils.isWholesaleSupplier(
                "Flipkart",
                "https://www.flipkart.com/noise-buds/p/itm123",
                "Noise Buds Trance",
                null,
                "Moq8242"
        ));
        assertEquals(null, SupplierProcurementUtils.sanitizeStockNote("Moq8242"));
        assertEquals(null, SupplierProcurementUtils.extractMinimumOrderQty("mOQ8", "Noise Buds Trance", null));
    }

    @Test
    void orchestratorCachesSuccessfulResultsToAvoidRepeatedProviderApiCalls() {
        AtomicInteger adapterCalls = new AtomicInteger(0);
        VendorSourceAdapter mockAdapter = new VendorSourceAdapter() {
            @Override
            public String getSourceName() {
                return "DISCOVERY";
            }

            @Override
            public boolean isEnabled() {
                return true;
            }

            @Override
            public boolean supportsUrl(String url) {
                return url != null && url.contains("indiamart.com");
            }

            @Override
            public Flux<String> discoverListingUrls(DiscoveryRequest request) {
                return Flux.empty();
            }

            @Override
            public Mono<List<ProviderProduct>> extractOffers(String listingUrl, DiscoveryRequest request) {
                return Mono.just(List.of());
            }

            @Override
            public Mono<DiscoveryResult> discoverAndExtract(DiscoveryRequest request) {
                adapterCalls.incrementAndGet();
                return Mono.just(new DiscoveryResult(
                        "DISCOVERY",
                        request.query(),
                        List.of("https://www.indiamart.com/proddetail/qubo-123.html"),
                        List.of(product("Qubo Smart Cam 360 3MP", "IndiaMART")),
                        Instant.now(),
                        true,
                        null
                ));
            }
        };

        DiscoveryOrchestrator orchestrator =
                new DiscoveryOrchestrator(new VendorSourceRegistry(List.of(mockAdapter)), 25, 15);

        DiscoveryRequest first = new DiscoveryRequest("Qubo Smart Cam 360", "in", "India", "English", true, 1, List.of());
        DiscoveryRequest repeat = new DiscoveryRequest("  qubo   smart cam 360 ", "in", "India", "English", true, 1, List.of());

        assertEquals(1, orchestrator.discoverAsProviderResults(first).block().get(0).products().size());
        assertEquals(1, orchestrator.discoverAsProviderResults(repeat).block().get(0).products().size());
        assertEquals(1, adapterCalls.get());
    }

    @Test
    void relevanceServiceMatchesCameraCamSynonymsAndNonModelResolutionUnits() {
        SearchRelevanceService service = new SearchRelevanceService();

        ProviderSearchResult input = new ProviderSearchResult(
                "DISCOVERY",
                "Qubo Smart Camera 360 3MP",
                List.of(
                        new ProviderProduct(
                                "Qubo Smart Cam 360 3MP",
                                "IndiaMART",
                                "indiamart.com",
                                null,
                                new BigDecimal("1490"),
                                null,
                                "INR",
                                "https://www.indiamart.com/proddetail/qubo-smart-cam-360-3mp-123.html",
                                null,
                                null,
                                "DISCOVERY",
                                OfferAvailability.UNKNOWN
                        ),
                        new ProviderProduct(
                                "Qubo Smart Cam 360 WiFi CCTV",
                                "IndiaMART",
                                "indiamart.com",
                                null,
                                new BigDecimal("1550"),
                                null,
                                "INR",
                                "https://www.indiamart.com/proddetail/qubo-smart-cam-360-456.html",
                                null,
                                null,
                                "DISCOVERY",
                                OfferAvailability.UNKNOWN
                        )
                ),
                Instant.now(),
                true,
                null
        );

        List<ProviderProduct> kept = service
                .filterRelevantResults("Qubo Smart Camera 360 3MP", List.of(input))
                .get(0).products();

        assertEquals(2, kept.size());
    }

    @Test
    void supplierProcurementDetectsWholesaleAndMoq() {
        assertTrue(SupplierProcurementUtils.isWholesaleSupplier(
                "IndiaMART Seller",
                "https://www.indiamart.com/proddetail/steel-bottle-123.html",
                "Milton Stainless Steel Bottle",
                null,
                null
        ));
        assertTrue(SupplierProcurementUtils.isWholesaleSupplier(
                "Balaji Enterprises",
                "https://balajienterprises.in/bottle",
                "Stainless Steel Water Bottle Wholesale Bulk Price",
                null,
                null
        ));
        assertEquals(50, SupplierProcurementUtils.extractMinimumOrderQty(
                "MOQ: 50 Pcs",
                "Steel Water Bottle",
                null
        ));
        assertEquals(100, SupplierProcurementUtils.extractMinimumOrderQty(
                null,
                "Milton Sipstar Bottle",
                "Minimum order quantity: 100 units for corporate gifting"
        ));
    }

    @Test
    void providerUrlUtilsRejectsGoogleShoppingAndUnwrapsRedirects() {
        assertNull(ProviderUrlUtils.resolveDirectVendorUrl(
                "https://www.google.com/search?ibp=oshop&q=Vicks+Vaporub"
        ));
        assertFalse(ProviderUrlUtils.isDirectVendorUrl(
                "https://shopping.google.co.in/product/123"
        ));
        assertEquals(
                "https://www.easymeds.in/product/vicks-vaporub-50ml",
                ProviderUrlUtils.resolveDirectVendorUrl(
                        "https://www.google.com/url?q=https%3A%2F%2Fwww.easymeds.in%2Fproduct%2Fvicks-vaporub-50ml&sa=U"
                )
        );
        assertTrue(ProviderUrlUtils.isDirectVendorUrl("https://www.easymeds.in/product/vicks-vaporub-50ml"));
    }

    @Test
    void directPageEnrichmentExtractsCamelCaseSellingPriceJson() {
        DirectPageEnrichmentService enricher =
                new DirectPageEnrichmentService(new ObjectMapper(), true);

        ProviderProduct noPriceProduct = new ProviderProduct(
                "Milton Sipstar 875ml Bottle",
                "Croma",
                "croma.com",
                null,
                null,
                null,
                "INR",
                "https://www.croma.com/milton-sipstar-875ml",
                null,
                null,
                "DISCOVERY",
                OfferAvailability.UNKNOWN
        );

        String html = """
                <html>
                  <body>
                    <script>window.__INITIAL_STATE__ = {"sellingPrice": "349.00", "mrp": 499};</script>
                    <div>In Stock</div>
                  </body>
                </html>
                """;

        ProviderProduct enriched = enricher.extractMetadata(noPriceProduct, html);
        assertEquals(new BigDecimal("349.00"), enriched.price());
        assertEquals(OfferAvailability.IN_STOCK, enriched.availability());
    }

    @Test
    void directPageEnrichmentExtractsDeliveryDateLocationsStockAndListSpecs() {
        DirectPageEnrichmentService enricher =
                new DirectPageEnrichmentService(new ObjectMapper(), true);

        String html = """
                <html>
                  <head>
                    <script type="application/ld+json">
                      {
                        "@context": "https://schema.org",
                        "@type": "Product",
                        "name": "JK Copier A4 Paper",
                        "offers": {
                          "@type": "Offer",
                          "price": "295",
                          "availability": "https://schema.org/InStock",
                          "shippingDetails": {
                            "@type": "OfferShippingDetails",
                            "deliveryTime": {
                              "@type": "ShippingDeliveryTime",
                              "transitTime": { "minValue": 2, "maxValue": 4, "unitCode": "DAY" }
                            },
                            "shippingDestination": { "addressCountry": "IN" }
                          }
                        }
                      }
                    </script>
                  </head>
                  <body>
                    <ul>
                      <li><strong>GSM:</strong> 75 GSM</li>
                      <li><strong>Colour:</strong> Bright White</li>
                    </ul>
                    <div>Delivery by Mon, 21 Dec · Pan India delivery</div>
                  </body>
                </html>
                """;

        ProviderProduct enriched = enricher.extractMetadata(
                product("JK Copier A4 Paper", "IndiaMART"),
                html
        );

        assertEquals(OfferAvailability.IN_STOCK, enriched.availability());
        assertEquals("75 GSM", enriched.specifications().get("GSM"));
        assertEquals("Bright White", enriched.specifications().get("Colour"));
        assertTrue(enriched.deliveryInformation().contains("Expected delivery: 2-4 days"));
        assertTrue(enriched.deliveryInformation().contains("Pan India delivery"));
    }

    private ProviderProduct product(String title, String merchant) {
        return new ProviderProduct(
                title,
                merchant,
                null,
                "p-1",
                new BigDecimal("11999"),
                null,
                "INR",
                "https://www.croma.com/vivo-t2x-5g",
                null,
                null,
                "DISCOVERY",
                OfferAvailability.UNKNOWN
        );
    }
}
