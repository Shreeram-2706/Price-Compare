
package com.pricecompare.pricecompare_backend.integration.serpapi;

import tools.jackson.databind.JsonNode;

import com.pricecompare.pricecompare_backend.config.ProviderProperties;
import com.pricecompare.pricecompare_backend.enums.OfferAvailability;
import com.pricecompare.pricecompare_backend.exception.ProviderIntegrationException;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderProduct;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderSearchRequest;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderSearchResult;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderUrlUtils;
import com.pricecompare.pricecompare_backend.integration.provider.ShoppingProvider;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class SerpApiAdapter implements ShoppingProvider {

    private static final Logger log = LoggerFactory.getLogger(SerpApiAdapter.class);
    private static final Duration IMMERSIVE_TIMEOUT = Duration.ofSeconds(7);
    private static final Set<String> NON_VENDOR_DOMAINS = Set.of(
            "youtube.com", "youtu.be", "wikipedia.org", "facebook.com", "instagram.com",
            "twitter.com", "x.com", "linkedin.com", "reddit.com", "quora.com",
            "pinterest.com", "pinterest.in", "justdial.com", "sulekha.com",
            "indiatimes.com", "ndtv.com", "indianexpress.com", "hindustantimes.com",
            "gsmarena.com", "gadgets360.com"
    );
    private static final Pattern INR_PRICE_PATTERN =
            Pattern.compile("(?:₹|INR|Rs\\.?)\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)", Pattern.CASE_INSENSITIVE);
    private static final String INDIA_B2B_SUPPLIER_SITES =
            "(site:indiamart.com OR site:tradeindia.com OR site:exportersindia.com "
                    + "OR site:moglix.com OR site:industrybuying.com)";
    private static final Map<String, String> DOMAIN_TO_RETAILER = Map.ofEntries(
            Map.entry("amazon.in", "Amazon India"),
            Map.entry("flipkart.com", "Flipkart"),
            Map.entry("meesho.com", "Meesho"),
            Map.entry("indiamart.com", "IndiaMART"),
            Map.entry("tradeindia.com", "TradeIndia"),
            Map.entry("exportersindia.com", "ExportersIndia"),
            Map.entry("moglix.com", "Moglix"),
            Map.entry("industrybuying.com", "Industrybuying"),
            Map.entry("lntsufin.com", "L&T-SuFin"),
            Map.entry("tolexo.com", "Tolexo"),
            Map.entry("supplyvan.com", "SupplyVan"),
            Map.entry("shakedeal.com", "ShakeDeal"),
            Map.entry("udaan.com", "Udaan"),
            Map.entry("power2sme.com", "Power2SME"),
            Map.entry("gem.gov.in", "GeM Portal"),
            Map.entry("croma.com", "Croma"),
            Map.entry("reliancedigital.in", "Reliance Digital"),
            Map.entry("vijaysales.com", "Vijay Sales"),
            Map.entry("jiomart.com", "JioMart"),
            Map.entry("tatacliq.com", "Tata CLiQ"),
            Map.entry("apple.com", "Apple India"),
            Map.entry("swiggy.com", "Swiggy Instamart"),
            Map.entry("blinkit.com", "Blinkit"),
            Map.entry("zeptonow.com", "Zepto")
    );

    private final WebClient webClient;
    private final ProviderProperties properties;

    public SerpApiAdapter(
            @Qualifier("serpApiWebClient") WebClient webClient,
            ProviderProperties properties
    ) {
        this.webClient = webClient;
        this.properties = properties;
    }

    @Override
    public String getProviderName() {
        return "SERPAPI";
    }

    @Override
    public boolean isEnabled() {
        return properties.getSerpapi().isEnabled();
    }

    @Override
    public Mono<ProviderSearchResult> search(ProviderSearchRequest request) {

        if (!isEnabled()) {
            return Mono.error(
                    new ProviderIntegrationException(
                            "SerpApi integration is disabled."
                    )
            );
        }

        String apiKey = properties.getSerpapi().getApiKey();

        if (apiKey == null || apiKey.isBlank()) {
            return Mono.error(
                    new ProviderIntegrationException(
                            "SerpApi API key is not configured."
                    )
            );
        }

        String countryCode = request.countryCode() == null
                ? "in"
                : request.countryCode().toLowerCase();

        String location = request.location() == null || request.location().isBlank()
                ? "India"
                : request.location();

        String language = "en";
        AtomicInteger serpApiCallCount = new AtomicInteger(0);
        int fallbackThreshold = Math.max(1, properties.getSerpapi().getOrganicFallbackThreshold());

        serpApiCallCount.incrementAndGet();
        Mono<List<ProviderProduct>> shoppingProductsMono = webClient.get()
                .uri(uriBuilder -> uriBuilder
                        .path("/search")
                        .queryParam("engine", "google_shopping")
                        .queryParam("q", request.query())
                        .queryParam("api_key", apiKey)
                        .queryParam("gl", countryCode)
                        .queryParam("hl", language)
                        .queryParam("location", location)
                        .build()
                )
                .retrieve()
                .onStatus(
                        status -> status.isError(),
                        response -> response.bodyToMono(String.class)
                                .defaultIfEmpty("No response body")
                                .flatMap(body -> {

                                    log.error("SerpApi HTTP Status: {}, Body: {}",
                                            response.statusCode().value(), body);

                                    return Mono.error(
                                            new ProviderIntegrationException(
                                                    "SerpApi returned HTTP "
                                                            + response.statusCode().value()
                                                            + ": " + body
                                            )
                                    );
                                })
                )
                .bodyToMono(JsonNode.class)
                .flatMap(response -> mapAndExpandResponse(
                        response,
                        request.query(),
                        countryCode,
                        apiKey,
                        serpApiCallCount
                ));

        Mono<List<ProviderProduct>> b2bSupplierMono = "in".equals(countryCode)
                ? fetchIndianB2bSupplierResults(request.query(), location, apiKey, serpApiCallCount)
                : Mono.just(List.of());

        return Mono.zip(b2bSupplierMono, shoppingProductsMono)
                .flatMap(tuple -> {
                    List<ProviderProduct> b2bProducts = tuple.getT1();
                    List<ProviderProduct> shoppingProducts = tuple.getT2();

                    List<ProviderProduct> combined = new ArrayList<>(b2bProducts);
                    combined.addAll(shoppingProducts);

                    if (!"in".equals(countryCode)) {
                        return Mono.just(combined);
                    }

                    boolean needsBroadIndiaFallback = combined.size() < fallbackThreshold;
                    boolean needsBulkFallback = request.bulkOrder() && b2bProducts.size() < 2;

                    if (!needsBroadIndiaFallback && !needsBulkFallback) {
                        return Mono.just(combined);
                    }

                    Mono<List<ProviderProduct>> broadFallbackMono = needsBroadIndiaFallback
                            ? fetchGeneralIndiaOrganicResults(request.query(), location, apiKey, serpApiCallCount)
                            : Mono.just(List.of());

                    Mono<List<ProviderProduct>> bulkFallbackMono = needsBulkFallback
                            ? fetchBulkSupplierOrganicResults(request.query(), location, apiKey, serpApiCallCount)
                            : Mono.just(List.of());

                    return Mono.zip(broadFallbackMono, bulkFallbackMono)
                            .map(extra -> {
                                combined.addAll(extra.getT1());
                                combined.addAll(extra.getT2());
                                return combined;
                            });
                })
                .map(combined -> {
                    log.info("SerpApi total products before relevance filter: {} (API calls used: {})",
                            combined.size(), serpApiCallCount.get());
                    return new ProviderSearchResult(
                            getProviderName(),
                            request.query(),
                            combined,
                            Instant.now(),
                            true,
                            null
                    );
                })
                .onErrorMap(
                        error -> !(error instanceof ProviderIntegrationException),
                        error -> new ProviderIntegrationException(
                                "Failed to retrieve shopping results from SerpApi.",
                                error
                        )
                );
    }

    private record ImmersiveCandidate(String token, String fallbackTitle, String fallbackImage) {}

    private Mono<List<ProviderProduct>> mapAndExpandResponse(
            JsonNode response,
            String query,
            String countryCode,
            String apiKey,
            AtomicInteger callCounter
    ) {
        if (response.has("error")) {
            String errorText = response.path("error").asText("");
            if (errorText.toLowerCase(Locale.ROOT).contains("hasn't returned any results")) {
                log.info("SerpApi google_shopping returned no results; falling back to organic vendor search.");
                return Mono.just(List.of());
            }
            return Mono.error(new ProviderIntegrationException(
                    "SerpApi error: " + errorText
            ));
        }

        List<ProviderProduct> baseProducts = new ArrayList<>();
        List<ImmersiveCandidate> immersiveCandidates = new ArrayList<>();
        Set<String> seenTokens = new LinkedHashSet<>();

        extractItems(response.path("shopping_results"), countryCode, baseProducts, immersiveCandidates, seenTokens);
        extractItems(response.path("inline_shopping_results"), countryCode, baseProducts, immersiveCandidates, seenTokens);

        int maxImmersive = Math.max(0, properties.getSerpapi().getMaxImmersiveProducts());
        if (immersiveCandidates.isEmpty() || maxImmersive == 0) {
            return Mono.just(baseProducts);
        }

        String primaryQueryTerm = extractPrimaryQueryTerm(query);
        Set<String> seenTitleKeys = new LinkedHashSet<>();

        List<ImmersiveCandidate> topCandidates = immersiveCandidates.stream()
                .filter(c -> !looksLikeAccessory(c.fallbackTitle()))
                .filter(c -> primaryQueryTerm == null
                        || c.fallbackTitle().toLowerCase(Locale.ROOT).contains(primaryQueryTerm))
                .filter(c -> seenTitleKeys.add(normalizeCandidateTitleKey(c.fallbackTitle())))
                .limit(maxImmersive)
                .toList();

        if (topCandidates.isEmpty()) {
            topCandidates = immersiveCandidates.stream()
                    .filter(c -> !looksLikeAccessory(c.fallbackTitle()))
                    .limit(maxImmersive)
                    .toList();
        }

        if (topCandidates.isEmpty()) {
            topCandidates = immersiveCandidates.stream()
                    .limit(maxImmersive)
                    .toList();
        }

        List<ImmersiveCandidate> candidatesToFetch = topCandidates;

        return Flux.fromIterable(candidatesToFetch)
                .flatMap(candidate -> fetchImmersiveStores(candidate, countryCode, apiKey, callCounter), 4)
                .collectList()
                .map(storeLists -> {
                    List<ProviderProduct> combined = new ArrayList<>(baseProducts);
                    int expandedStores = 0;
                    for (List<ProviderProduct> stores : storeLists) {
                        combined.addAll(stores);
                        expandedStores += stores.size();
                    }
                    log.info("SerpApi expanded {} immersive candidates -> {} store offers",
                            candidatesToFetch.size(), expandedStores);
                    return combined;
                });
    }

    private String extractPrimaryQueryTerm(String query) {
        if (query == null || query.isBlank()) {
            return null;
        }
        for (String token : query.trim().toLowerCase(Locale.ROOT).split("[^a-z0-9]+")) {
            if (token.length() >= 3) {
                return token;
            }
        }
        return null;
    }

    private String normalizeCandidateTitleKey(String title) {
        if (title == null) {
            return "";
        }
        String clean = title.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9\\s]", " ").replaceAll("\\s+", " ").trim();
        return clean.length() > 42 ? clean.substring(0, 42) : clean;
    }

    private void extractItems(
            JsonNode results,
            String countryCode,
            List<ProviderProduct> products,
            List<ImmersiveCandidate> immersiveCandidates,
            Set<String> seenTokens
    ) {
        if (!results.isArray()) {
            return;
        }

        for (JsonNode item : results) {
            BigDecimal price = getDecimal(item, "extracted_price");
            if (price == null || price.signum() < 0) {
                continue;
            }

            String title = getText(item, "title");
            if (title == null || title.isBlank()) {
                continue;
            }

            // Skip explicitly second-hand / refurbished items returned by Google Shopping.
            if (getText(item, "second_hand_condition") != null) {
                continue;
            }

            String thumbnail = firstImageUrl(
                    getText(item, "thumbnail"),
                    getText(item, "serpapi_thumbnail"),
                    getText(item, "image")
            );
            String snippet = decodeHtmlEntities(getText(item, "snippet"));

            // Only retain direct non-Google merchant links; Google Shopping popups are expanded via immersive_product_page_token.
            String directOfferUrl = ProviderUrlUtils.resolveDirectVendorUrl(getText(item, "link"));
            if (directOfferUrl == null) {
                directOfferUrl = ProviderUrlUtils.resolveDirectVendorUrl(
                        getText(item.path("merchant"), "link")
                );
            }

            if (directOfferUrl != null) {
                products.add(new ProviderProduct(
                        title,
                        getText(item, "source"),
                        ProviderUrlUtils.extractHostDomain(directOfferUrl),
                        getText(item, "product_id"),
                        price,
                        getDecimal(item, "extracted_old_price"),
                        getCurrency(countryCode),
                        directOfferUrl,
                        thumbnail,
                        getText(item, "delivery"),
                        getProviderName(),
                        OfferAvailability.UNKNOWN,
                        snippet
                ));
            }

            String pageToken = getText(item, "immersive_product_page_token");
            if (pageToken != null && seenTokens.add(pageToken)) {
                immersiveCandidates.add(new ImmersiveCandidate(pageToken, title, thumbnail));
            }
        }
    }

    private Mono<List<ProviderProduct>> fetchImmersiveStores(
            ImmersiveCandidate candidate,
            String countryCode,
            String apiKey,
            AtomicInteger callCounter
    ) {
        callCounter.incrementAndGet();
        return webClient.get()
                .uri(uriBuilder -> uriBuilder
                        .path("/search")
                        .queryParam("engine", "google_immersive_product")
                        .queryParam("page_token", candidate.token())
                        .queryParam("more_stores", "true")
                        .queryParam("api_key", apiKey)
                        .build()
                )
                .retrieve()
                .bodyToMono(JsonNode.class)
                .timeout(IMMERSIVE_TIMEOUT)
                .map(json -> mapImmersiveStores(json, candidate, countryCode))
                .onErrorResume(error -> {
                    log.warn("SerpApi immersive store fetch skipped: {}", error.getMessage());
                    return Mono.just(List.of());
                });
    }

    private Mono<List<ProviderProduct>> fetchIndianB2bSupplierResults(
            String query,
            String location,
            String apiKey,
            AtomicInteger callCounter
    ) {
        String supplierQuery = query + " " + INDIA_B2B_SUPPLIER_SITES;
        return executeGoogleOrganicSearch(supplierQuery, location, apiKey, callCounter);
    }

    private Mono<List<ProviderProduct>> fetchBulkSupplierOrganicResults(
            String query,
            String location,
            String apiKey,
            AtomicInteger callCounter
    ) {
        String bulkQuery = query + " wholesale supplier India";
        return executeGoogleOrganicSearch(bulkQuery, location, apiKey, callCounter);
    }

    private Mono<List<ProviderProduct>> fetchGeneralIndiaOrganicResults(
            String query,
            String location,
            String apiKey,
            AtomicInteger callCounter
    ) {
        String indiaQuery = query + " buy online India";
        return executeGoogleOrganicSearch(indiaQuery, location, apiKey, callCounter);
    }

    private Mono<List<ProviderProduct>> executeGoogleOrganicSearch(
            String searchQuery,
            String location,
            String apiKey,
            AtomicInteger callCounter
    ) {
        callCounter.incrementAndGet();
        return webClient.get()
                .uri(uriBuilder -> uriBuilder
                        .path("/search")
                        .queryParam("engine", "google")
                        .queryParam("q", searchQuery)
                        .queryParam("gl", "in")
                        .queryParam("hl", "en")
                        .queryParam("location", location)
                        .queryParam("num", "20")
                        .queryParam("api_key", apiKey)
                        .build()
                )
                .retrieve()
                .bodyToMono(JsonNode.class)
                .timeout(IMMERSIVE_TIMEOUT)
                .map(this::mapOrganicRetailerResults)
                .onErrorResume(error -> {
                    log.warn("SerpApi organic Indian vendor lookup skipped: {}", error.getMessage());
                    return Mono.just(List.of());
                });
    }

    private List<ProviderProduct> mapOrganicRetailerResults(JsonNode response) {
        if (response == null || response.has("error")) {
            return List.of();
        }

        List<ProviderProduct> products = new ArrayList<>();
        JsonNode organicResults = response.path("organic_results");
        if (!organicResults.isArray()) {
            return products;
        }

        for (JsonNode item : organicResults) {
            String title = getText(item, "title");
            String link = ProviderUrlUtils.resolveDirectVendorUrl(getText(item, "link"));
            String domain = ProviderUrlUtils.extractHostDomain(link);
            if (title == null || link == null || domain == null || isNonVendorDomain(domain)) {
                continue;
            }
            String retailerName = resolveIndianRetailerName(domain);
            if (retailerName == null) {
                continue;
            }

            // Skip category/search pages on retailers; focus on product pages or rich-priced snippets.
            if (isSearchOrCategoryUrl(link)) {
                continue;
            }

            String snippet = decodeHtmlEntities(getText(item, "snippet"));
            BigDecimal price = extractRichSnippetPrice(item, snippet, title);
            OfferAvailability availability = extractRichSnippetAvailability(item);
            String thumbnail = extractOrganicThumbnail(item);

            products.add(new ProviderProduct(
                    cleanRetailerTitle(title),
                    retailerName,
                    domain,
                    null,
                    price,
                    null,
                    "INR",
                    link,
                    thumbnail,
                    null,
                    getProviderName(),
                    availability,
                    snippet
            ));
        }

        return products;
    }

    private BigDecimal extractRichSnippetPrice(JsonNode item, String snippet, String title) {
        JsonNode richSnippet = item.path("rich_snippet");
        for (String section : List.of("top", "bottom")) {
            JsonNode sec = richSnippet.path(section);
            JsonNode detected = sec.path("detected_extensions");
            BigDecimal price = getDecimal(detected, "price");
            String currency = getText(detected, "currency");
            if (price != null && price.signum() > 0
                    && (currency == null || currency.equalsIgnoreCase("INR") || currency.equals("₹"))) {
                return price;
            }
            JsonNode extensions = sec.path("extensions");
            if (extensions.isArray()) {
                for (JsonNode ext : extensions) {
                    BigDecimal parsed = parseInrPrice(ext.asText(""));
                    if (parsed != null) {
                        return parsed;
                    }
                }
            }
        }
        BigDecimal snippetPrice = parseInrPrice(snippet);
        return snippetPrice != null ? snippetPrice : parseInrPrice(title);
    }

    private OfferAvailability extractRichSnippetAvailability(JsonNode item) {
        JsonNode richSnippet = item.path("rich_snippet");
        for (String section : List.of("top", "bottom")) {
            JsonNode sec = richSnippet.path(section);
            String stock = getText(sec.path("detected_extensions"), "stock");
            if (stock != null) {
                String lower = stock.toLowerCase(Locale.ROOT);
                if (lower.contains("out of stock")) {
                    return OfferAvailability.OUT_OF_STOCK;
                }
                if (lower.contains("in stock")) {
                    return OfferAvailability.IN_STOCK;
                }
            }
            JsonNode extensions = sec.path("extensions");
            if (extensions.isArray()) {
                for (JsonNode ext : extensions) {
                    String lower = ext.asText("").toLowerCase(Locale.ROOT);
                    if (lower.contains("out of stock")) {
                        return OfferAvailability.OUT_OF_STOCK;
                    }
                    if (lower.contains("in stock")) {
                        return OfferAvailability.IN_STOCK;
                    }
                }
            }
        }
        return OfferAvailability.UNKNOWN;
    }

    private BigDecimal parseInrPrice(String text) {
        return ProviderUrlUtils.extractProductInrPrice(text);
    }

    private boolean isNonVendorDomain(String domain) {
        if (domain == null || domain.isBlank()) {
            return true;
        }
        for (String blocked : NON_VENDOR_DOMAINS) {
            if (domain.equals(blocked) || domain.endsWith("." + blocked)) {
                return true;
            }
        }
        return false;
    }

    private String resolveIndianRetailerName(String domain) {
        if (domain == null) {
            return null;
        }
        for (Map.Entry<String, String> entry : DOMAIN_TO_RETAILER.entrySet()) {
            if (domain.equals(entry.getKey()) || domain.endsWith("." + entry.getKey())) {
                return entry.getValue();
            }
        }
        int dot = domain.indexOf('.');
        if (dot > 1) {
            String base = domain.substring(0, dot);
            return Character.toUpperCase(base.charAt(0)) + base.substring(1);
        }
        return domain;
    }

    private boolean isSearchOrCategoryUrl(String url) {
        String lower = url.toLowerCase(Locale.ROOT);
        return lower.contains("/s?") || lower.contains("/search?")
                || lower.contains("/search/") || lower.matches(".*[?&]q=.*");
    }

    private String decodeHtmlEntities(String text) {
        if (text == null || text.isBlank()) {
            return text;
        }
        return text.replace("&nbsp;", " ")
                .replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replaceAll("\\s+", " ")
                .trim();
    }

    private String cleanRetailerTitle(String title) {
        return title
                .replaceAll("(?i)\\s*[-|:]\\s*(Amazon\\.in|Flipkart\\.com|Flipkart|Croma|Reliance Digital|Vijay Sales|JioMart|Tata CLiQ|Apple \\(IN\\)|IndiaMART|TradeIndia|ExportersIndia|Moglix|Industrybuying).*$", "")
                .trim();
    }

    private List<ProviderProduct> mapImmersiveStores(
            JsonNode json,
            ImmersiveCandidate candidate,
            String countryCode
    ) {
        JsonNode productResults = json.path("product_results");
        if (productResults.isMissingNode() || productResults.isNull()) {
            return List.of();
        }

        String productTitle = getText(productResults, "title");
        if (productTitle == null) {
            productTitle = candidate.fallbackTitle();
        }

        String productImage = candidate.fallbackImage();
        JsonNode thumbnails = productResults.path("thumbnails");
        if (thumbnails.isArray() && !thumbnails.isEmpty()) {
            String firstThumb = normalizeImageUrl(thumbnails.get(0).asText(null));
            if (firstThumb != null) {
                productImage = firstThumb;
            }
        }
        if (productImage == null) {
            JsonNode media = productResults.path("media");
            if (media.isArray() && !media.isEmpty()) {
                JsonNode firstMedia = media.get(0);
                productImage = firstImageUrl(
                        getText(firstMedia, "link"),
                        getText(firstMedia, "image")
                );
            }
        }

        String productDescription = extractImmersiveDescription(productResults);
        Map<String, String> productSpecs = extractImmersiveSpecs(productResults);

        JsonNode stores = productResults.path("stores");
        if (!stores.isArray() || stores.isEmpty()) {
            return List.of();
        }

        List<ProviderProduct> storeProducts = new ArrayList<>();
        for (JsonNode store : stores) {
            BigDecimal price = getDecimal(store, "extracted_price");
            String storeName = getText(store, "name");
            if (price == null || price.signum() <= 0 || storeName == null) {
                continue;
            }

            String storeTitle = getText(store, "title");
            String resolvedTitle = storeTitle != null ? storeTitle : productTitle;
            String storeLink = ProviderUrlUtils.resolveDirectVendorUrl(getText(store, "link"));
            if (storeLink == null) {
                continue;
            }

            List<String> details = readStringArray(store.path("details_and_offers"));
            if (isUsedOrRefurbishedStore(store, details)) {
                continue;
            }
            OfferAvailability storeAvailability = parseStoreAvailability(details);
            String stockNote = extractStockNoteFromDetails(details);
            String shipping = getText(store, "shipping");
            if (shipping == null) {
                shipping = extractDeliveryFromDetails(details);
            }

            String storeImage = firstImageUrl(getText(store, "thumbnail"), productImage);

            storeProducts.add(new ProviderProduct(
                    resolvedTitle,
                    storeName,
                    ProviderUrlUtils.extractHostDomain(storeLink),
                    null,
                    price,
                    getDecimal(store, "extracted_original_price"),
                    getCurrency(countryCode),
                    storeLink,
                    storeImage,
                    shipping,
                    getProviderName(),
                    storeAvailability,
                    productDescription,
                    stockNote,
                    productSpecs
            ));
        }

        return storeProducts;
    }

    private Map<String, String> extractImmersiveSpecs(JsonNode productResults) {
        JsonNode features = productResults.path("about_the_product").path("features");
        if (!features.isArray() || features.isEmpty()) {
            return Map.of();
        }
        Map<String, String> specs = new java.util.LinkedHashMap<>();
        for (JsonNode feature : features) {
            if (feature.isObject()) {
                String title = getText(feature, "title");
                String value = getText(feature, "value");
                if (title != null && value != null) {
                    specs.putIfAbsent(title, value);
                }
            }
        }
        return specs.isEmpty() ? Map.of() : Map.copyOf(specs);
    }

    private String extractStockNoteFromDetails(List<String> details) {
        for (String detail : details) {
            String lower = detail.toLowerCase(Locale.ROOT);
            if (lower.matches(".*\\b\\d+\\b.*(in stock|left|available|min\\.?\\s*order).*")) {
                return detail;
            }
        }
        return null;
    }

    private String extractImmersiveDescription(JsonNode productResults) {
        StringBuilder sb = new StringBuilder();
        String baseDesc = getText(productResults, "description");
        JsonNode about = productResults.path("about_the_product");
        String aboutDesc = getText(about, "description");

        String primaryDesc = aboutDesc != null ? aboutDesc : baseDesc;
        if (primaryDesc != null) {
            sb.append(primaryDesc.trim());
        }

        JsonNode features = about.path("features");
        if (features.isArray() && !features.isEmpty()) {
            List<String> highlights = new ArrayList<>();
            for (JsonNode feature : features) {
                if (feature.isTextual()) {
                    highlights.add(feature.asText().trim());
                } else if (feature.isObject()) {
                    String title = getText(feature, "title");
                    String value = getText(feature, "value");
                    if (title != null && value != null) {
                        highlights.add(title + ": " + value);
                    } else if (value != null) {
                        highlights.add(value);
                    }
                }
            }
            if (!highlights.isEmpty()) {
                if (!sb.isEmpty()) {
                    sb.append(" | ");
                }
                sb.append(String.join(" • ", highlights));
            }
        }

        String combined = sb.toString().trim();
        return combined.isEmpty() ? null : combined;
    }

    private List<String> readStringArray(JsonNode node) {
        if (!node.isArray() || node.isEmpty()) {
            return List.of();
        }
        List<String> items = new ArrayList<>();
        for (JsonNode entry : node) {
            String text = entry.asText("").trim();
            if (!text.isEmpty()) {
                items.add(text);
            }
        }
        return items;
    }

    private boolean isUsedOrRefurbishedStore(JsonNode store, List<String> details) {
        String condition = getText(store, "condition");
        if (condition != null) {
            String lower = condition.toLowerCase(Locale.ROOT);
            if (lower.contains("used") || lower.contains("refurbished") || lower.contains("pre-owned")) {
                return true;
            }
        }
        for (String detail : details) {
            String lower = detail.toLowerCase(Locale.ROOT);
            if (lower.contains("refurbished") || lower.contains("pre-owned")
                    || lower.contains("second hand") || lower.matches(".*\\bused\\b.*")) {
                return true;
            }
        }
        return false;
    }

    private OfferAvailability parseStoreAvailability(List<String> details) {
        for (String detail : details) {
            String lower = detail.toLowerCase(Locale.ROOT);
            if (lower.contains("out of stock") || lower.contains("sold out")) {
                return OfferAvailability.OUT_OF_STOCK;
            }
            if (lower.contains("in stock")) {
                return OfferAvailability.IN_STOCK;
            }
        }
        return OfferAvailability.UNKNOWN;
    }

    private String extractDeliveryFromDetails(List<String> details) {
        List<String> deliveryParts = new ArrayList<>();
        for (String detail : details) {
            String lower = detail.toLowerCase(Locale.ROOT);
            if (lower.contains("delivery") || lower.contains("shipping") || lower.contains("return")) {
                deliveryParts.add(detail);
            }
        }
        return deliveryParts.isEmpty() ? null : String.join(" · ", deliveryParts);
    }

    private boolean looksLikeAccessory(String title) {
        if (title == null) {
            return false;
        }
        String lower = title.toLowerCase();
        return lower.contains("back cover")
                || lower.contains("phone case")
                || lower.contains("mobile cover")
                || lower.contains("tempered glass")
                || lower.contains("screen guard")
                || lower.contains("screen protector");
    }

    private BigDecimal getDecimal(JsonNode node, String field) {

        JsonNode value = node.path(field);

        if (value.isNumber()) {
            return value.decimalValue();
        }

        return null;
    }

    private String getText(JsonNode node, String field) {

        JsonNode value = node.path(field);

        if (value.isMissingNode() || value.isNull()) {
            return null;
        }

        String text = value.asText();

        return text.isBlank() ? null : text;
    }

    private String extractOrganicThumbnail(JsonNode item) {
        JsonNode richTop = item.path("rich_snippet").path("top");
        JsonNode cseImages = item.path("pagemap").path("cse_image");
        String cseSrc = cseImages.isArray() && !cseImages.isEmpty()
                ? getText(cseImages.get(0), "src")
                : null;
        return firstImageUrl(
                getText(item, "thumbnail"),
                getText(richTop, "thumbnail"),
                getText(richTop, "image"),
                cseSrc
        );
    }

    private String firstImageUrl(String... candidates) {
        for (String candidate : candidates) {
            String normalized = normalizeImageUrl(candidate);
            if (normalized != null) {
                return normalized;
            }
        }
        return null;
    }

    private String normalizeImageUrl(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.startsWith("//")) {
            return "https:" + trimmed;
        }
        return (trimmed.startsWith("http://") || trimmed.startsWith("https://")) ? trimmed : null;
    }

    private String getCurrency(String countryCode) {

        if ("in".equalsIgnoreCase(countryCode)) {
            return "INR";
        }

        return null;
    }
}
