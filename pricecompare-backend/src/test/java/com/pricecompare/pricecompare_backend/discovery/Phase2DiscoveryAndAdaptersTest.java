package com.pricecompare.pricecompare_backend.discovery;

import com.pricecompare.pricecompare_backend.adapters.AmazonIndiaAdapter;
import com.pricecompare.pricecompare_backend.adapters.CromaAdapter;
import com.pricecompare.pricecompare_backend.adapters.ExportersIndiaAdapter;
import com.pricecompare.pricecompare_backend.adapters.FlipkartAdapter;
import com.pricecompare.pricecompare_backend.adapters.IndiaMartAdapter;
import com.pricecompare.pricecompare_backend.adapters.IndustryBuyingAdapter;
import com.pricecompare.pricecompare_backend.adapters.JioMartAdapter;
import com.pricecompare.pricecompare_backend.adapters.LtSufinAdapter;
import com.pricecompare.pricecompare_backend.adapters.MeeshoAdapter;
import com.pricecompare.pricecompare_backend.adapters.MoglixAdapter;
import com.pricecompare.pricecompare_backend.adapters.RelianceDigitalAdapter;
import com.pricecompare.pricecompare_backend.adapters.SnapdealAdapter;
import com.pricecompare.pricecompare_backend.adapters.TradeIndiaAdapter;
import com.pricecompare.pricecompare_backend.adapters.VendorSourceAdapter;
import com.pricecompare.pricecompare_backend.adapters.VijaySalesAdapter;
import com.pricecompare.pricecompare_backend.config.VendorAdapterProperties;
import com.pricecompare.pricecompare_backend.enums.OfferAvailability;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderProduct;
import com.pricecompare.pricecompare_backend.normalization.OfferNormalizer;
import com.pricecompare.pricecompare_backend.scraping.HtmlDocumentParser;
import com.pricecompare.pricecompare_backend.scraping.HttpPageFetcher;
import com.pricecompare.pricecompare_backend.scraping.RobotsTxtService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.ExchangeFunction;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class Phase2DiscoveryAndAdaptersTest {

    private record FixtureContext(
            VendorAdapterProperties properties,
            HtmlDocumentParser htmlParser,
            OfferNormalizer offerNormalizer,
            DiscoveredWebsiteStore websiteStore,
            HttpPageFetcher pageFetcher,
            RobotsTxtService robotsTxtService
    ) {}

    private FixtureContext createContext(Map<String, ClientResponseFactory> routes) {
        VendorAdapterProperties properties = new VendorAdapterProperties();
        properties.setMaxPagesPerSource(2);
        properties.setMaxListingsPerSource(10);
        properties.setRequestTimeoutSeconds(5);

        ExchangeFunction exchangeFunction = request -> {
            String url = request.url().toString();
            ClientResponseFactory factory = routes.get(url);
            if (factory != null) {
                return Mono.just(factory.create(request));
            }
            if (url.endsWith("/robots.txt")) {
                return Mono.just(htmlResponse(HttpStatus.OK, "User-agent: *\nAllow: /\n"));
            }
            return Mono.just(htmlResponse(HttpStatus.NOT_FOUND, "Not Found"));
        };

        WebClient webClient = WebClient.builder().exchangeFunction(exchangeFunction).build();
        HttpPageFetcher pageFetcher = new HttpPageFetcher(webClient, properties);
        RobotsTxtService robotsTxtService = new RobotsTxtService(pageFetcher, properties);
        HtmlDocumentParser htmlParser = new HtmlDocumentParser(new ObjectMapper());
        OfferNormalizer offerNormalizer = new OfferNormalizer();
        DiscoveredWebsiteStore websiteStore = new DiscoveredWebsiteStore();

        return new FixtureContext(properties, htmlParser, offerNormalizer, websiteStore, pageFetcher, robotsTxtService);
    }

    @FunctionalInterface
    private interface ClientResponseFactory {
        ClientResponse create(ClientRequest request);
    }

    private static ClientResponse htmlResponse(HttpStatus status, String body) {
        return ClientResponse.create(status)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.TEXT_HTML_VALUE)
                .body(body)
                .build();
    }

    private List<VendorSourceAdapter> instantiateAllAdapters(FixtureContext ctx) {
        return List.of(
                new IndiaMartAdapter(ctx.pageFetcher(), ctx.htmlParser(), ctx.robotsTxtService(), ctx.offerNormalizer(), ctx.websiteStore(), ctx.properties()),
                new TradeIndiaAdapter(ctx.pageFetcher(), ctx.htmlParser(), ctx.robotsTxtService(), ctx.offerNormalizer(), ctx.websiteStore(), ctx.properties()),
                new ExportersIndiaAdapter(ctx.pageFetcher(), ctx.htmlParser(), ctx.robotsTxtService(), ctx.offerNormalizer(), ctx.websiteStore(), ctx.properties()),
                new MoglixAdapter(ctx.pageFetcher(), ctx.htmlParser(), ctx.robotsTxtService(), ctx.offerNormalizer(), ctx.websiteStore(), ctx.properties()),
                new IndustryBuyingAdapter(ctx.pageFetcher(), ctx.htmlParser(), ctx.robotsTxtService(), ctx.offerNormalizer(), ctx.websiteStore(), ctx.properties()),
                new LtSufinAdapter(ctx.pageFetcher(), ctx.htmlParser(), ctx.robotsTxtService(), ctx.offerNormalizer(), ctx.websiteStore(), ctx.properties()),
                new AmazonIndiaAdapter(ctx.pageFetcher(), ctx.htmlParser(), ctx.robotsTxtService(), ctx.offerNormalizer(), ctx.websiteStore(), ctx.properties()),
                new FlipkartAdapter(ctx.pageFetcher(), ctx.htmlParser(), ctx.robotsTxtService(), ctx.offerNormalizer(), ctx.websiteStore(), ctx.properties()),
                new CromaAdapter(ctx.pageFetcher(), ctx.htmlParser(), ctx.robotsTxtService(), ctx.offerNormalizer(), ctx.websiteStore(), ctx.properties()),
                new RelianceDigitalAdapter(ctx.pageFetcher(), ctx.htmlParser(), ctx.robotsTxtService(), ctx.offerNormalizer(), ctx.websiteStore(), ctx.properties()),
                new JioMartAdapter(ctx.pageFetcher(), ctx.htmlParser(), ctx.robotsTxtService(), ctx.offerNormalizer(), ctx.websiteStore(), ctx.properties()),
                new MeeshoAdapter(ctx.pageFetcher(), ctx.htmlParser(), ctx.robotsTxtService(), ctx.offerNormalizer(), ctx.websiteStore(), ctx.properties()),
                new SnapdealAdapter(ctx.pageFetcher(), ctx.htmlParser(), ctx.robotsTxtService(), ctx.offerNormalizer(), ctx.websiteStore(), ctx.properties()),
                new VijaySalesAdapter(ctx.pageFetcher(), ctx.htmlParser(), ctx.robotsTxtService(), ctx.offerNormalizer(), ctx.websiteStore(), ctx.properties())
        );
    }

    @Test
    void supportsUrlAndAdapterRegistrationCoverAll14Platforms() {
        FixtureContext ctx = createContext(Map.of());
        List<VendorSourceAdapter> adapters = instantiateAllAdapters(ctx);
        VendorSourceRegistry registry = new VendorSourceRegistry(adapters);

        assertEquals(14, registry.getAllAdapters().size());
        assertEquals(14, registry.getEnabledAdapters().size());

        assertTrue(registry.findAdapterForUrl("https://www.indiamart.com/proddetail/a4-paper-123.html").isPresent());
        assertTrue(registry.findAdapterForUrl("https://www.tradeindia.com/products/a4-sheet-456.html").isPresent());
        assertTrue(registry.findAdapterForUrl("https://www.exportersindia.com/product-detail/paper-12.htm").isPresent());
        assertTrue(registry.findAdapterForUrl("https://www.moglix.com/jk-copier-a4/mp/msn123").isPresent());
        assertTrue(registry.findAdapterForUrl("https://www.industrybuying.com/a4-paper-OFF.123/").isPresent());
        assertTrue(registry.findAdapterForUrl("https://www.lntsufin.com/product/a4-paper").isPresent());
        assertTrue(registry.findAdapterForUrl("https://www.amazon.in/dp/B0EXAMPLE1").isPresent());
        assertTrue(registry.findAdapterForUrl("https://www.flipkart.com/jk-a4/p/itm123").isPresent());
        assertTrue(registry.findAdapterForUrl("https://www.croma.com/hp-laptop/p/300123").isPresent());
        assertTrue(registry.findAdapterForUrl("https://www.reliancedigital.in/laptop/p/49123").isPresent());
        assertTrue(registry.findAdapterForUrl("https://www.jiomart.com/p/electronics/laptop/123").isPresent());
        assertTrue(registry.findAdapterForUrl("https://www.meesho.com/a4-sheets/p/abc123").isPresent());
        assertTrue(registry.findAdapterForUrl("https://www.snapdeal.com/product/hp-laptop/12345").isPresent());
        assertTrue(registry.findAdapterForUrl("https://www.vijaysales.com/laptop/p/21999").isPresent());

        assertFalse(registry.findAdapterForUrl("https://unknown-store.example/item/1").isPresent());

        // Verify per-adapter toggle
        ctx.properties().getMeesho().setEnabled(false);
        assertEquals(13, registry.getEnabledAdapters().size());
    }

    @Test
    void indiaMartExtractsMultipleIndividualSellersFromNextDataAndHtml() {
        String searchUrl = "https://dir.indiamart.com/search.mp?ss=A4+Paper";
        String listingUrl = "https://www.indiamart.com/proddetail/a4-copier-paper-80-gsm-12345.html";

        String searchHtml = """
                <html><body>
                  <a href="https://www.indiamart.com/proddetail/a4-copier-paper-80-gsm-12345.html">A4 Paper 80 GSM</a>
                </body></html>
                """;

        String listingHtml = """
                <html>
                  <head>
                    <title>A4 Copier Paper 80 GSM - IndiaMART</title>
                    <script id="__NEXT_DATA__" type="application/json">
                    {
                      "props": {
                        "pageProps": {
                          "products": [
                            {
                              "itemName": "JK Copier A4 Paper 80 GSM (500 Sheets)",
                              "price": "240",
                              "companyName": "Shree Ganesh Paper Mart",
                              "companyUrl": "https://www.indiamart.com/shree-ganesh-paper/",
                              "city": "Mumbai",
                              "state": "Maharashtra",
                              "moq": "10 Reams"
                            },
                            {
                              "itemName": "TNPL A4 Printing Paper 80 GSM",
                              "price": "225",
                              "companyName": "Apex Stationery Suppliers",
                              "companyUrl": "https://www.indiamart.com/apex-stationery/",
                              "city": "Chennai",
                              "state": "Tamil Nadu",
                              "moq": "20 Reams"
                            }
                          ]
                        }
                      }
                    }
                    </script>
                  </head>
                  <body>
                    <h1>A4 Copier Paper 80 GSM</h1>
                    <table class="spec-table">
                      <tr><th>GSM</th><td>80 GSM</td></tr>
                      <tr><th>Paper Size</th><td>A4</td></tr>
                    </table>
                  </body>
                </html>
                """;

        FixtureContext ctx = createContext(Map.of(
                searchUrl, req -> htmlResponse(HttpStatus.OK, searchHtml),
                listingUrl, req -> htmlResponse(HttpStatus.OK, listingHtml)
        ));

        IndiaMartAdapter adapter = new IndiaMartAdapter(
                ctx.pageFetcher(), ctx.htmlParser(), ctx.robotsTxtService(),
                ctx.offerNormalizer(), ctx.websiteStore(), ctx.properties()
        );

        DiscoveryResult result = adapter.discoverAndExtract(new DiscoveryRequest("A4 Paper")).block();
        assertNotNull(result);
        assertTrue(result.successful());
        assertEquals(2, result.offers().size(), "IndiaMART should preserve each individual seller separately");

        ProviderProduct seller1 = result.offers().get(0);
        assertEquals("IndiaMART - Shree Ganesh Paper Mart", seller1.merchantName());
        assertEquals(new BigDecimal("240"), seller1.price());
        assertEquals("INR", seller1.currency());
        assertTrue(seller1.deliveryInformation().contains("Mumbai"));
        assertTrue(seller1.stockNote().contains("10 Reams"));
        assertEquals("80 GSM", seller1.specifications().get("GSM"));

        ProviderProduct seller2 = result.offers().get(1);
        assertEquals("IndiaMART - Apex Stationery Suppliers", seller2.merchantName());
        assertEquals(new BigDecimal("225"), seller2.price());
        assertTrue(seller2.deliveryInformation().contains("Chennai"));
    }

    @Test
    void tradeIndiaExtractsIndividualSuppliersFromHtmlCards() {
        String searchUrl = "https://www.tradeindia.com/search.html?keyword=A4+Paper";
        String listingUrl = "https://www.tradeindia.com/products/a4-copier-paper-9988.html";

        String searchHtml = """
                <html><body>
                  <a href="/products/a4-copier-paper-9988.html">A4 Copier Paper</a>
                </body></html>
                """;

        String listingHtml = """
                <html><body>
                  <h1>A4 Copier Paper 75 GSM</h1>
                  <div class="supplier-card">
                    <a class="company-name" href="https://www.tradeindia.com/seller/bharat-paper-co/">Bharat Paper Co.</a>
                    <span class="product-title">A4 Copier Paper 75 GSM</span>
                    <span class="price">₹210 / Ream</span>
                    <span class="city">New Delhi, Delhi</span>
                    <span class="moq">MOQ: 50 Packs</span>
                  </div>
                  <div class="supplier-card">
                    <a class="company-name" href="https://www.tradeindia.com/seller/metro-office-needs/">Metro Office Needs</a>
                    <span class="product-title">A4 Copier Paper 75 GSM</span>
                    <span class="price">₹218 / Ream</span>
                    <span class="city">Bengaluru, Karnataka</span>
                    <span class="moq">MOQ: 25 Packs</span>
                  </div>
                </body></html>
                """;

        FixtureContext ctx = createContext(Map.of(
                searchUrl, req -> htmlResponse(HttpStatus.OK, searchHtml),
                listingUrl, req -> htmlResponse(HttpStatus.OK, listingHtml)
        ));

        TradeIndiaAdapter adapter = new TradeIndiaAdapter(
                ctx.pageFetcher(), ctx.htmlParser(), ctx.robotsTxtService(),
                ctx.offerNormalizer(), ctx.websiteStore(), ctx.properties()
        );

        DiscoveryResult result = adapter.discoverAndExtract(new DiscoveryRequest("A4 Paper")).block();
        assertNotNull(result);
        assertTrue(result.successful());
        assertEquals(2, result.offers().size());
        assertEquals("TradeIndia - Bharat Paper Co.", result.offers().get(0).merchantName());
        assertEquals(new BigDecimal("210"), result.offers().get(0).price());
        assertEquals("TradeIndia - Metro Office Needs", result.offers().get(1).merchantName());
        assertEquals(new BigDecimal("218"), result.offers().get(1).price());
    }

    @Test
    void paginationAndJsonLdAndDuplicateRemovalWorkAcrossPages() {
        String page1Url = "https://www.croma.com/searchB?q=Laptop%3Arelevance";
        String page2Url = "https://www.croma.com/searchB?q=Laptop%3Arelevance&page=2";
        String p1 = "https://www.croma.com/hp-15-laptop/p/101";
        String p2 = "https://www.croma.com/dell-inspiron-15/p/102";

        String page1Html = """
                <html>
                  <head><link rel="next" href="/searchB?q=Laptop%3Arelevance&amp;page=2" /></head>
                  <body>
                    <a href="https://www.croma.com/hp-15-laptop/p/101">HP 15</a>
                    <a href="https://www.croma.com/hp-15-laptop/p/101">HP 15 Duplicate Link</a>
                  </body>
                </html>
                """;
        String page2Html = """
                <html><body>
                  <a href="/dell-inspiron-15/p/102">Dell Inspiron</a>
                </body></html>
                """;

        String product1Html = """
                <html>
                  <head>
                    <script type="application/ld+json">
                    {
                      "@context": "https://schema.org",
                      "@type": "Product",
                      "name": "HP 15 Core i5 16GB 512GB SSD",
                      "brand": {"@type": "Brand", "name": "HP"},
                      "offers": {
                        "@type": "Offer",
                        "price": "52990",
                        "priceCurrency": "INR",
                        "availability": "https://schema.org/InStock",
                        "seller": {"@type": "Organization", "name": "Croma Retail"}
                      }
                    }
                    </script>
                  </head>
                  <body>
                    <dl>
                      <dt>RAM</dt><dd>16 GB</dd>
                      <dt>Storage</dt><dd>512 GB SSD</dd>
                    </dl>
                  </body>
                </html>
                """;
        String product2Html = """
                <html>
                  <head>
                    <meta property="og:title" content="Dell Inspiron 15 Laptop" />
                    <meta property="product:price:amount" content="54990" />
                  </head>
                  <body><span>In Stock</span></body>
                </html>
                """;

        FixtureContext ctx = createContext(Map.of(
                page1Url, req -> htmlResponse(HttpStatus.OK, page1Html),
                page2Url, req -> htmlResponse(HttpStatus.OK, page2Html),
                p1, req -> htmlResponse(HttpStatus.OK, product1Html),
                p2, req -> htmlResponse(HttpStatus.OK, product2Html)
        ));

        CromaAdapter adapter = new CromaAdapter(
                ctx.pageFetcher(), ctx.htmlParser(), ctx.robotsTxtService(),
                ctx.offerNormalizer(), ctx.websiteStore(), ctx.properties()
        );

        DiscoveryResult result = adapter.discoverAndExtract(new DiscoveryRequest("Laptop")).block();
        assertNotNull(result);
        assertTrue(result.successful());
        assertEquals(2, result.offers().size(), "Duplicate URLs on page 1 must be deduplicated, page 2 must be followed");

        ProviderProduct first = result.offers().get(0);
        assertEquals("HP 15 Core i5 16GB 512GB SSD", first.productTitle());
        assertEquals(new BigDecimal("52990"), first.price());
        assertEquals(OfferAvailability.IN_STOCK, first.availability());
        assertEquals("Croma Retail", first.merchantName());
        assertEquals("16 GB", first.specifications().get("RAM"));
        assertEquals("HP", first.specifications().get("Brand"));
    }

    @Test
    void robotsTxtAndCaptchaFailureHandlingAreRespected() {
        String searchUrl = "https://www.amazon.in/s?k=A4+Paper";
        String blockedListing = "https://www.amazon.in/dp/B0BLOCKED1";

        FixtureContext ctx = createContext(Map.of(
                "https://www.amazon.in/robots.txt", req -> htmlResponse(HttpStatus.OK, "User-agent: *\nDisallow: /dp/\n"),
                searchUrl, req -> htmlResponse(HttpStatus.OK, "<a href='https://www.amazon.in/dp/B0BLOCKED1'>Item</a>"),
                blockedListing, req -> htmlResponse(HttpStatus.OK, "<html><body>Enter the characters you see below - CAPTCHA</body></html>")
        ));

        assertFalse(Boolean.TRUE.equals(ctx.robotsTxtService().isAllowed(blockedListing).block()));
        assertTrue(Boolean.TRUE.equals(ctx.robotsTxtService().isAllowed(searchUrl).block()));

        AmazonIndiaAdapter adapter = new AmazonIndiaAdapter(
                ctx.pageFetcher(), ctx.htmlParser(), ctx.robotsTxtService(),
                ctx.offerNormalizer(), ctx.websiteStore(), ctx.properties()
        );

        DiscoveryResult result = adapter.discoverAndExtract(new DiscoveryRequest("A4 Paper")).block();
        assertNotNull(result);
        assertTrue(result.offers().isEmpty(), "Disallowed/CAPTCHA pages must not produce fabricated offers");
    }

    @Test
    void websiteDiscoveryEngineDeduplicatesAndRoutesThroughOrchestrator() {
        String ddgUrl = "https://html.duckduckgo.com/html/?q=A4+Paper+buy+online+India+price";
        String bingUrl = "https://www.bing.com/search?q=A4+Paper+buy+online+India+price&cc=in";
        String productUrl = "https://www.moglix.com/jk-copier-a4-paper/mp/msn101";

        String ddgHtml = """
                <html><body>
                  <a class="result__a" href="https://duckduckgo.com/l/?uddg=https%3A%2F%2Fwww.moglix.com%2Fjk-copier-a4-paper%2Fmp%2Fmsn101">Moglix</a>
                  <a class="result__a" href="https://www.youtube.com/watch?v=123">Video Review</a>
                </body></html>
                """;
        String bingHtml = """
                <html><body>
                  <a href="https://www.moglix.com/jk-copier-a4-paper/mp/msn101">Duplicate Moglix</a>
                </body></html>
                """;
        String moglixSearchHtml = "<html><body></body></html>";
        String moglixProductHtml = """
                <html><head>
                  <meta property="og:title" content="JK Copier A4 Paper 75 GSM" />
                  <meta property="product:price:amount" content="265" />
                </head><body><span>In Stock</span></body></html>
                """;

        FixtureContext ctx = createContext(Map.of(
                ddgUrl, req -> htmlResponse(HttpStatus.OK, ddgHtml),
                bingUrl, req -> htmlResponse(HttpStatus.OK, bingHtml),
                "https://www.moglix.com/search?q=A4+Paper", req -> htmlResponse(HttpStatus.OK, moglixSearchHtml),
                productUrl, req -> htmlResponse(HttpStatus.OK, moglixProductHtml)
        ));

        WebsiteDiscoveryEngine engine = new WebsiteDiscoveryEngine(
                ctx.pageFetcher(), ctx.htmlParser(), ctx.offerNormalizer(), ctx.websiteStore(), ctx.properties()
        );
        Map<String, List<String>> discovered = engine.discoverUrlsByDomain(new DiscoveryRequest("A4 Paper")).block();
        assertNotNull(discovered);
        assertEquals(1, discovered.get("moglix.com").size(), "Duplicate URLs across DuckDuckGo and Bing must be removed");
        assertNull(discovered.get("youtube.com"), "Non-vendor domains like youtube.com must be filtered out");

        MoglixAdapter moglix = new MoglixAdapter(
                ctx.pageFetcher(), ctx.htmlParser(), ctx.robotsTxtService(),
                ctx.offerNormalizer(), ctx.websiteStore(), ctx.properties()
        );
        VendorSourceRegistry registry = new VendorSourceRegistry(List.of(moglix));
        DiscoveryOrchestrator orchestrator = new DiscoveryOrchestrator(registry, engine, 30, 0);

        List<DiscoveryResult> results = orchestrator.discoverAll(new DiscoveryRequest("A4 Paper")).block();
        assertNotNull(results);
        assertEquals(1, results.size());
        assertEquals(1, results.get(0).offers().size());
        assertEquals("JK Copier A4 Paper 75 GSM", results.get(0).offers().get(0).productTitle());
        assertEquals(new BigDecimal("265"), results.get(0).offers().get(0).price());
    }

    @Test
    void offerNormalizerNormalizesCurrencyDomainAndRetailer() {
        OfferNormalizer normalizer = new OfferNormalizer();
        ProviderProduct raw = new ProviderProduct(
                "Sample Product",
                null,
                null,
                "ID-1",
                new BigDecimal("999"),
                null,
                "₹",
                "https://www.flipkart.com/sample/p/123",
                null,
                null,
                "Flipkart",
                OfferAvailability.IN_STOCK,
                null,
                null,
                Map.of()
        );

        ProviderProduct normalized = normalizer.normalize(raw, "in");
        assertEquals("INR", normalized.currency());
        assertEquals("flipkart.com", normalized.merchantDomain());
        assertEquals("Flipkart", normalized.merchantName());
    }

    @Test
    void bingCkARedirectAndSitemapAndFeedDiscoveryWorkIndependently() {
        String encodedTarget = java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString("https://www.snapdeal.com/product/a4-paper/999".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String bingCkUrl = "https://www.bing.com/ck/a?!&&p=abc&u=a1" + encodedTarget + "&ntb=1";

        FixtureContext ctx = createContext(Map.of(
                "https://dir.indiamart.com/robots.txt", req -> htmlResponse(HttpStatus.OK,
                        "User-agent: *\nDisallow: /search.mp\nSitemap: https://dir.indiamart.com/impcat-pmcat-sitemap.xml\n"),
                "https://dir.indiamart.com/impcat-pmcat-sitemap.xml", req -> htmlResponse(HttpStatus.OK,
                        "<urlset><url><loc>https://dir.indiamart.com/impcat/a4-paper.html</loc></url></urlset>"),
                "https://dir.indiamart.com/", req -> htmlResponse(HttpStatus.OK,
                        "<html><head><link rel=\"alternate\" type=\"application/rss+xml\" href=\"https://dir.indiamart.com/feed.xml\" /></head>"
                                + "<body><a href=\"https://www.vendor-a4-mart.in/a4-paper\">Vendor Outbound A4</a></body></html>"),
                "https://dir.indiamart.com/feed.xml", req -> htmlResponse(HttpStatus.OK,
                        "<rss><channel><item><link>https://www.moglix.com/a4-paper-feed/mp/1</link></item></channel></rss>")
        ));

        WebsiteDiscoveryEngine engine = new WebsiteDiscoveryEngine(
                ctx.pageFetcher(), ctx.htmlParser(), ctx.robotsTxtService(),
                ctx.offerNormalizer(), ctx.websiteStore(), ctx.properties()
        );

        assertEquals("https://www.snapdeal.com/product/a4-paper/999", engine.normalizeCandidateUrl(bingCkUrl));

        List<String> sitemaps = ctx.robotsTxtService().getSitemapUrls("https://dir.indiamart.com").block();
        assertNotNull(sitemaps);
        assertEquals(List.of("https://dir.indiamart.com/impcat-pmcat-sitemap.xml"), sitemaps);

        List<String> sitemapUrls = engine.discoverFromSitemaps("A4 paper").block();
        assertNotNull(sitemapUrls);
        assertTrue(sitemapUrls.contains("https://dir.indiamart.com/impcat/a4-paper.html"));

        List<String> categoryAndFeedUrls = engine.discoverFromAllowedCategoriesAndFeeds("A4 paper").block();
        assertNotNull(categoryAndFeedUrls);
        assertTrue(categoryAndFeedUrls.contains("https://www.vendor-a4-mart.in/a4-paper"));
        assertTrue(categoryAndFeedUrls.contains("https://www.moglix.com/a4-paper-feed/mp/1"));
    }

    @Test
    void tradeIndiaExtractsMultipleSuppliersFromNextData() {
        String searchUrl = "https://www.tradeindia.com/search.html?keyword=A4+Paper";
        String listingUrl = "https://www.tradeindia.com/products/a4-paper-111.html";

        String listingHtml = """
                <html><head>
                  <script id="__NEXT_DATA__" type="application/json">
                  {
                    "props": {
                      "pageProps": {
                        "suppliers": [
                          {
                            "product_name": "JK Copier A4 Paper 80 GSM",
                            "company_name": "Surya Paper Agencies",
                            "city": "Pune",
                            "state": "Maharashtra",
                            "price": "235",
                            "moq": "10 Reams",
                            "company_url": "https://www.tradeindia.com/seller/surya-paper/"
                          },
                          {
                            "product_name": "Bilt Matrix A4 Paper 80 GSM",
                            "company_name": "Shakti Traders",
                            "city": "Jaipur",
                            "state": "Rajasthan",
                            "price": "228",
                            "moq": "25 Reams"
                          }
                        ]
                      }
                    }
                  }
                  </script>
                </head><body><h1>A4 Paper</h1></body></html>
                """;

        FixtureContext ctx = createContext(Map.of(
                searchUrl, req -> htmlResponse(HttpStatus.OK, "<a href=\"" + listingUrl + "\">A4</a>"),
                listingUrl, req -> htmlResponse(HttpStatus.OK, listingHtml)
        ));

        TradeIndiaAdapter adapter = new TradeIndiaAdapter(
                ctx.pageFetcher(), ctx.htmlParser(), ctx.robotsTxtService(),
                ctx.offerNormalizer(), ctx.websiteStore(), ctx.properties()
        );

        DiscoveryResult result = adapter.discoverAndExtract(new DiscoveryRequest("A4 Paper")).block();
        assertNotNull(result);
        assertEquals(2, result.offers().size());
        assertEquals("TradeIndia - Surya Paper Agencies", result.offers().get(0).merchantName());
        assertEquals("TradeIndia - Shakti Traders", result.offers().get(1).merchantName());
    }

    @Test
    void flipkartUsesActualSellerOrUnknownNeverFlipkart() {
        String searchUrl = "https://www.flipkart.com/search?q=A4+Paper";
        String withSellerUrl = "https://www.flipkart.com/item-with-seller/p/itm1";
        String withoutSellerUrl = "https://www.flipkart.com/item-no-seller/p/itm2";

        String withSellerHtml = """
                <html><head>
                  <script type="application/ld+json">
                  {"@type":"Product","name":"TNPL A4 Paper 80 GSM","offers":{"@type":"Offer","price":"390","priceCurrency":"INR","availability":"https://schema.org/InStock"}}
                  </script>
                </head><body><div id="sellerName"><span><span>SuperComNet</span></span></div></body></html>
                """;
        String withoutSellerHtml = """
                <html><head>
                  <script type="application/ld+json">
                  {"@type":"Product","name":"JK A4 Paper 80 GSM","offers":{"@type":"Offer","price":"410","priceCurrency":"INR","availability":"https://schema.org/InStock"}}
                  </script>
                </head><body></body></html>
                """;

        FixtureContext ctx = createContext(Map.of(
                searchUrl, req -> htmlResponse(HttpStatus.OK,
                        "<a href=\"" + withSellerUrl + "\">A</a><a href=\"" + withoutSellerUrl + "\">B</a>"),
                withSellerUrl, req -> htmlResponse(HttpStatus.OK, withSellerHtml),
                withoutSellerUrl, req -> htmlResponse(HttpStatus.OK, withoutSellerHtml)
        ));

        FlipkartAdapter adapter = new FlipkartAdapter(
                ctx.pageFetcher(), ctx.htmlParser(), ctx.robotsTxtService(),
                ctx.offerNormalizer(), ctx.websiteStore(), ctx.properties()
        );

        DiscoveryResult result = adapter.discoverAndExtract(new DiscoveryRequest("A4 Paper")).block();
        assertNotNull(result);
        assertEquals(2, result.offers().size());
        assertEquals("SuperComNet", result.offers().get(0).merchantName());
        assertEquals("UNKNOWN", result.offers().get(1).merchantName());
    }

    @Test
    void snapdealDeduplicatesCanonicalMerchantVariants() {
        String searchUrl = "https://www.snapdeal.com/search?keyword=A4+Paper";
        String p1 = "https://www.snapdeal.com/product/a4-sheet/1";
        String p2 = "https://www.snapdeal.com/product/a4-sheet/2";

        String html1 = """
                <html><head><script type="application/ld+json">
                {"@type":"Product","name":"Freedy A4 80 GSM","offers":{"@type":"Offer","price":"164","priceCurrency":"INR","seller":{"@type":"Organization","name":"CRAFTHOUSE GLOBAL PRIVATE LIMITED"}}}
                </script></head><body></body></html>
                """;
        String html2 = """
                <html><head><script type="application/ld+json">
                {"@type":"Product","name":"Freedy A4 80 GSM","offers":{"@type":"Offer","price":"164","priceCurrency":"INR","seller":{"@type":"Organization","name":"Craft House"}}}
                </script></head><body></body></html>
                """;

        FixtureContext ctx = createContext(Map.of(
                searchUrl, req -> htmlResponse(HttpStatus.OK, "<a href=\"" + p1 + "\">1</a><a href=\"" + p2 + "\">2</a>"),
                p1, req -> htmlResponse(HttpStatus.OK, html1),
                p2, req -> htmlResponse(HttpStatus.OK, html2)
        ));

        SnapdealAdapter adapter = new SnapdealAdapter(
                ctx.pageFetcher(), ctx.htmlParser(), ctx.robotsTxtService(),
                ctx.offerNormalizer(), ctx.websiteStore(), ctx.properties()
        );

        DiscoveryResult result = adapter.discoverAndExtract(new DiscoveryRequest("A4 Paper")).block();
        assertNotNull(result);
        assertEquals(1, result.offers().size(), "Duplicate offers from CRAFTHOUSE GLOBAL PRIVATE LIMITED and Craft House should deduplicate");
    }

    @Test
    void irrelevantSitemapUrlsAndNonProductUrlsAndHomepageBannersAreRejected() {
        FixtureContext ctx = createContext(Map.of(
                "https://www.moglix.com/robots.txt", req -> htmlResponse(HttpStatus.OK,
                        "User-agent: *\nDisallow: /search*\nSitemap: https://www.moglix.com/sitemap.xml\n"),
                "https://www.moglix.com/sitemap.xml", req -> htmlResponse(HttpStatus.OK,
                        "<urlset>"
                                + "<url><loc>https://www.moglix.com/apnacam-1080p-camera/mp/msn1</loc></url>"
                                + "<url><loc>https://www.moglix.com/jk-a4-paper-80-gsm/mp/msn2</loc></url>"
                                + "</urlset>"),
                "https://www.moglix.com/jk-a4-paper-80-gsm/mp/msn2", req -> htmlResponse(HttpStatus.OK,
                        "<html><head><meta property=\"og:title\" content=\"JK A4 Paper 80 GSM\" />"
                                + "<meta property=\"product:price:amount\" content=\"280\" /></head><body>In Stock</body></html>"),
                "https://www.lntsufin.com/", req -> htmlResponse(HttpStatus.OK,
                        "<html><head><meta property=\"og:title\" content=\"Get best quote for power tools\" />"
                                + "<meta property=\"product:price:amount\" content=\"25\" /></head><body></body></html>")
        ));

        MoglixAdapter moglix = new MoglixAdapter(
                ctx.pageFetcher(), ctx.htmlParser(), ctx.robotsTxtService(),
                ctx.offerNormalizer(), ctx.websiteStore(), ctx.properties()
        );
        DiscoveryResult moglixResult = moglix.discoverAndExtract(new DiscoveryRequest("A4 paper 80 GSM")).block();
        assertNotNull(moglixResult);
        assertEquals(1, moglixResult.offers().size(), "1080p camera URL must be rejected, only A4 paper 80 GSM kept");
        assertEquals("JK A4 Paper 80 GSM", moglixResult.offers().get(0).productTitle());
        assertEquals("UNKNOWN", moglixResult.offers().get(0).merchantName(), "Generic HTML without seller must report UNKNOWN");

        VijaySalesAdapter vijaySales = new VijaySalesAdapter(
                ctx.pageFetcher(), ctx.htmlParser(), ctx.robotsTxtService(),
                ctx.offerNormalizer(), ctx.websiteStore(), ctx.properties()
        );
        assertTrue(vijaySales.supportsUrl("https://www.vijaysales.com/p/197712/item"));
        assertFalse(vijaySales.discoverListingUrls(new DiscoveryRequest("A4 paper")).collectList().block().contains("https://www.vijaysales.com/faqs.html"));

        LtSufinAdapter ltSufin = new LtSufinAdapter(
                ctx.pageFetcher(), ctx.htmlParser(), ctx.robotsTxtService(),
                ctx.offerNormalizer(), ctx.websiteStore(), ctx.properties()
        );
        DiscoveryResult ltResult = ltSufin.discoverAndExtract(new DiscoveryRequest("A4 paper 80 GSM")).block();
        assertNotNull(ltResult);
        assertTrue(ltResult.offers().isEmpty(), "Homepage banner must not be treated as a product offer");
    }

    @Test
    void amazonExtractsActualSellerOrMarksUnknown() {
        String searchUrl = "https://www.amazon.in/s?k=A4+paper+80+GSM";
        String dpWithSeller = "https://www.amazon.in/dp/B0SELLER1";
        String dpNoSeller = "https://www.amazon.in/dp/B0NOSELLER2";

        FixtureContext ctx = createContext(Map.of(
                searchUrl, req -> htmlResponse(HttpStatus.OK,
                        "<a href=\"" + dpWithSeller + "\">A</a><a href=\"" + dpNoSeller + "\">B</a>"),
                dpWithSeller, req -> htmlResponse(HttpStatus.OK,
                        "<html><head><meta property=\"og:title\" content=\"JK A4 Paper 80 GSM\" /><meta property=\"product:price:amount\" content=\"299\" /></head>"
                                + "<body><a id=\"sellerProfileTriggerId\">Cloudtail India</a><span>In Stock</span></body></html>"),
                dpNoSeller, req -> htmlResponse(HttpStatus.OK,
                        "<html><head><meta property=\"og:title\" content=\"TNPL A4 Paper 80 GSM\" /><meta property=\"product:price:amount\" content=\"310\" /></head>"
                                + "<body><span>In Stock</span></body></html>")
        ));

        AmazonIndiaAdapter amazon = new AmazonIndiaAdapter(
                ctx.pageFetcher(), ctx.htmlParser(), ctx.robotsTxtService(),
                ctx.offerNormalizer(), ctx.websiteStore(), ctx.properties()
        );
        DiscoveryResult result = amazon.discoverAndExtract(new DiscoveryRequest("A4 paper 80 GSM")).block();
        assertNotNull(result);
        assertEquals(2, result.offers().size());
        assertEquals("Cloudtail India", result.offers().get(0).merchantName());
        assertEquals("UNKNOWN", result.offers().get(1).merchantName());
    }

    @Test
    void independentVendorAdapterExtractsDiscoveredDealerAndRejectsInformationalDomains() {
        String dealerUrl = "https://www.bharatstationery.in/a4-paper-80-gsm-500-sheets";
        String infoUrl = "https://www.papersizes.org/a4-paper-80-gsm";

        FixtureContext ctx = createContext(Map.of(
                dealerUrl, req -> htmlResponse(HttpStatus.OK,
                        """
                        <html><head><script type="application/ld+json">
                        {"@type":"Product","name":"JK Copier A4 Paper 80 GSM 500 Sheets","offers":{"@type":"Offer","price":"265","priceCurrency":"INR","availability":"https://schema.org/InStock","seller":{"@type":"Organization","name":"Bharat Stationery Mart"}}}
                        </script></head><body></body></html>
                        """),
                infoUrl, req -> htmlResponse(HttpStatus.OK, "<html><head><title>A4 Paper Sizes</title></head></html>")
        ));

        com.pricecompare.pricecompare_backend.adapters.IndependentVendorAdapter independentAdapter =
                new com.pricecompare.pricecompare_backend.adapters.IndependentVendorAdapter(
                        ctx.pageFetcher(), ctx.htmlParser(), ctx.robotsTxtService(),
                        ctx.offerNormalizer(), ctx.websiteStore(), ctx.properties()
                );

        assertTrue(independentAdapter.supportsUrl(dealerUrl));
        assertFalse(independentAdapter.supportsUrl(infoUrl), "Informational domain papersizes.org must be rejected");
        assertFalse(independentAdapter.supportsUrl("https://www.flipkart.com/a4/p/1"), "Marketplace domains belong to specific adapters");

        DiscoveryRequest req = new DiscoveryRequest("A4 paper 80 GSM", "in", "India", "English", true, 1, List.of(dealerUrl, infoUrl));
        DiscoveryResult result = independentAdapter.discoverAndExtract(req).block();
        assertNotNull(result);
        assertEquals(1, result.offers().size());
        assertEquals("Bharat Stationery Mart", result.offers().get(0).merchantName());
        assertEquals(new BigDecimal("265"), result.offers().get(0).price());
    }

    @Test
    void indiaMartImpcatExtractsMultipleIndividualSuppliers() {
        String impcatUrl = "https://dir.indiamart.com/impcat/a4-size-copier-paper.html";
        String impcatHtml = """
                <html><body>
                  <div>
                    <a href="https://www.indiamart.com/proddetail/a4-copy-paper-80gsm-101.html">A4 Copy Paper 80gsm</a>
                    <span>₹245 / Ream</span>
                    <span class="city">Mumbai</span>
                    <a href="https://www.indiamart.com/anmolartnframes/">Anmol Collection</a>
                  </div>
                  <div>
                    <a href="https://www.indiamart.com/proddetail/jk-a4-80gsm-paper-102.html">JK A4 80 GSM Copier Paper</a>
                    <span>₹255 / Ream</span>
                    <span class="city">Delhi</span>
                    <a href="https://www.indiamart.com/ib-monotaro-private-limited/">IB Monotaro Private Limited</a>
                  </div>
                </body></html>
                """;

        FixtureContext ctx = createContext(Map.of(
                "https://dir.indiamart.com/robots.txt", req -> htmlResponse(HttpStatus.OK,
                        "User-agent: *\nDisallow: /search.mp\nSitemap: https://dir.indiamart.com/impcat-pmcat-sitemap.xml\n"),
                "https://dir.indiamart.com/impcat-pmcat-sitemap.xml", req -> htmlResponse(HttpStatus.OK,
                        "<urlset><url><loc>" + impcatUrl + "</loc></url></urlset>"),
                impcatUrl, req -> htmlResponse(HttpStatus.OK, impcatHtml)
        ));

        IndiaMartAdapter adapter = new IndiaMartAdapter(
                ctx.pageFetcher(), ctx.htmlParser(), ctx.robotsTxtService(),
                ctx.offerNormalizer(), ctx.websiteStore(), ctx.properties()
        );

        DiscoveryResult result = adapter.discoverAndExtract(new DiscoveryRequest("A4 paper 80 GSM")).block();
        assertNotNull(result);
        assertEquals(2, result.offers().size());
        assertEquals("IndiaMART - Anmol Collection", result.offers().get(0).merchantName());
        assertEquals("IndiaMART - IB Monotaro Private Limited", result.offers().get(1).merchantName());
    }

    @Test
    void recordsDiagnosticsForBlockedEmptyAndJavaScriptRequiredPages() {
        FixtureContext ctx = createContext(Map.of(
                "https://www.croma.com/searchB?q=A4+paper%3Arelevance", req -> htmlResponse(HttpStatus.FORBIDDEN, "Access Denied"),
                "https://www.tradeindia.com/search.html?keyword=A4+paper", req -> htmlResponse(HttpStatus.OK,
                        "<html><head><script id=\"__NEXT_DATA__\">{\"props\":{\"pageProps\":{}},\"autoExport\":true}</script></head><body></body></html>"),
                "https://www.snapdeal.com/search?keyword=A4+paper", req -> htmlResponse(HttpStatus.OK, "")
        ));

        assertEquals(DiscoveryDiagnosticStatus.HTTP_BLOCKED,
                ctx.pageFetcher().fetchWithDiagnostics("https://www.croma.com/searchB?q=A4+paper%3Arelevance").block().status());
        assertEquals(DiscoveryDiagnosticStatus.JAVASCRIPT_REQUIRED,
                ctx.pageFetcher().fetchWithDiagnostics("https://www.tradeindia.com/search.html?keyword=A4+paper").block().status());
        assertEquals(DiscoveryDiagnosticStatus.EMPTY_PAGE,
                ctx.pageFetcher().fetchWithDiagnostics("https://www.snapdeal.com/search?keyword=A4+paper").block().status());

        // Partial discovery failure in orchestrator: Croma blocked while Snapdeal succeeds
        CromaAdapter croma = new CromaAdapter(ctx.pageFetcher(), ctx.htmlParser(), ctx.robotsTxtService(),
                ctx.offerNormalizer(), ctx.websiteStore(), ctx.properties());
        SnapdealAdapter snapdeal = new SnapdealAdapter(ctx.pageFetcher(), ctx.htmlParser(), ctx.robotsTxtService(),
                ctx.offerNormalizer(), ctx.websiteStore(), ctx.properties());
        DiscoveryOrchestrator orchestrator = new DiscoveryOrchestrator(new VendorSourceRegistry(List.of(croma, snapdeal)), 15, 0);

        List<DiscoveryResult> results = orchestrator.discoverAll(new DiscoveryRequest("A4 paper")).block();
        assertNotNull(results);
        assertEquals(2, results.size());
        assertTrue(ctx.websiteStore().getDiagnostics().stream()
                .anyMatch(d -> d.status() == DiscoveryDiagnosticStatus.HTTP_BLOCKED));
    }
}
