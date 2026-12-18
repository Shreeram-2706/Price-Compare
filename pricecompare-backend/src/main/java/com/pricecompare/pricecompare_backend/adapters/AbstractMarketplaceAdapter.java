package com.pricecompare.pricecompare_backend.adapters;

import com.pricecompare.pricecompare_backend.config.VendorAdapterProperties;
import com.pricecompare.pricecompare_backend.discovery.DiscoveredWebsiteStore;
import com.pricecompare.pricecompare_backend.discovery.DiscoveryDiagnosticStatus;
import com.pricecompare.pricecompare_backend.discovery.DiscoveryRequest;
import com.pricecompare.pricecompare_backend.discovery.DiscoveryResult;
import com.pricecompare.pricecompare_backend.discovery.DomainDiagnostic;
import com.pricecompare.pricecompare_backend.enums.OfferAvailability;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderProduct;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderUrlUtils;
import com.pricecompare.pricecompare_backend.normalization.OfferNormalizer;
import com.pricecompare.pricecompare_backend.scraping.HtmlDocumentParser;
import com.pricecompare.pricecompare_backend.scraping.HttpPageFetcher;
import com.pricecompare.pricecompare_backend.scraping.RobotsTxtService;
import com.pricecompare.pricecompare_backend.service.SupplierProcurementUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Reusable base implementation of {@link VendorSourceAdapter} providing robots.txt checks,
 * paginated listing discovery, URL deduplication, JSON-LD/meta/table extraction, and normalization.
 */
public abstract class AbstractMarketplaceAdapter implements VendorSourceAdapter {

    protected final Logger log = LoggerFactory.getLogger(getClass());

    protected final HttpPageFetcher pageFetcher;
    protected final HtmlDocumentParser htmlParser;
    protected final RobotsTxtService robotsTxtService;
    protected final OfferNormalizer offerNormalizer;
    protected final DiscoveredWebsiteStore websiteStore;
    protected final VendorAdapterProperties properties;

    protected AbstractMarketplaceAdapter(
            HttpPageFetcher pageFetcher,
            HtmlDocumentParser htmlParser,
            RobotsTxtService robotsTxtService,
            OfferNormalizer offerNormalizer,
            DiscoveredWebsiteStore websiteStore,
            VendorAdapterProperties properties
    ) {
        this.pageFetcher = pageFetcher;
        this.htmlParser = htmlParser;
        this.robotsTxtService = robotsTxtService;
        this.offerNormalizer = offerNormalizer;
        this.websiteStore = websiteStore;
        this.properties = properties;
    }

    protected abstract Set<String> getSupportedDomains();

    protected abstract String buildSearchUrl(String encodedQuery, int page);

    protected abstract boolean isProductListingUrl(String url);

    protected List<String> getPermittedEntryUrls(DiscoveryRequest request) {
        return List.of();
    }

    protected boolean supportsDirectSearchExtraction() {
        return true;
    }

    @Override
    public boolean supportsUrl(String url) {
        String domain = ProviderUrlUtils.extractHostDomain(url);
        if (domain == null) {
            return false;
        }
        String lower = domain.toLowerCase(Locale.ROOT);
        for (String supported : getSupportedDomains()) {
            if (lower.equals(supported) || lower.endsWith("." + supported)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public Flux<String> discoverListingUrls(DiscoveryRequest request) {
        if (request == null || request.query() == null || request.query().isBlank()) {
            return Flux.empty();
        }
        String encodedQuery = URLEncoder.encode(request.query().trim(), StandardCharsets.UTF_8);
        int maxPages = properties != null ? Math.max(1, properties.getMaxPagesPerSource()) : 2;
        int maxListings = properties != null ? Math.max(1, properties.getMaxListingsPerSource()) : 15;

        String firstSearchUrl = buildSearchUrl(encodedQuery, 1);
        return fetchPaginatedListingUrls(firstSearchUrl, encodedQuery, 1, maxPages, maxListings, new LinkedHashSet<>())
                .flatMap(urls -> urls.isEmpty()
                        ? discoverFromPermittedSitemapsAndEntries(request, firstSearchUrl, maxListings)
                        : Mono.just(urls))
                .flatMapMany(Flux::fromIterable);
    }

    private Mono<List<String>> discoverFromPermittedSitemapsAndEntries(
            DiscoveryRequest request,
            String searchUrl,
            int maxListings
    ) {
        List<String> tokens = java.util.Arrays.stream(request.query().toLowerCase(Locale.ROOT).split("[^a-z0-9]+"))
                .filter(t -> t.length() >= 2)
                .distinct()
                .toList();

        List<String> entries = new ArrayList<>(getPermittedEntryUrls(request));
        String baseOrigin = extractOrigin(searchUrl);

        Mono<List<String>> entryFlux = entries.isEmpty()
                ? Mono.just(List.of())
                : Flux.fromIterable(entries)
                        .filterWhen(u -> robotsTxtService.isAllowed(u).onErrorReturn(false))
                        .flatMap(entryUrl -> pageFetcher.fetchHtml(entryUrl)
                                .map(html -> {
                                    List<String> matched = new ArrayList<>();
                                    for (HtmlDocumentParser.AnchorLink link : htmlParser.extractAnchors(html, entryUrl)) {
                                        String u = link.url();
                                        if (supportsUrl(u) && isProductListingUrl(u)) {
                                            String hay = u + " " + (link.text() != null ? link.text() : "");
                                            if (tokens.isEmpty() || matchesQueryTokensStrongly(hay, tokens)) {
                                                matched.add(u);
                                            }
                                        }
                                    }
                                    return matched;
                                }), 2)
                        .flatMapIterable(l -> l)
                        .distinct()
                        .take(maxListings)
                        .collectList()
                        .onErrorReturn(List.of());

        Mono<List<String>> sitemapFlux = baseOrigin == null
                ? Mono.just(List.of())
                : robotsTxtService.getSitemapUrls(baseOrigin)
                        .flatMapMany(Flux::fromIterable)
                        .take(3)
                        .flatMap(sm -> fetchMatchingSitemapUrls(sm, tokens, 0))
                        .filter(u -> supportsUrl(u) && isProductListingUrl(u))
                        .filterWhen(u -> robotsTxtService.isAllowed(u).onErrorReturn(false))
                        .distinct()
                        .take(maxListings)
                        .collectList()
                        .onErrorReturn(List.of());

        return Mono.zip(entryFlux, sitemapFlux)
                .map(tuple -> {
                    Set<String> combined = new LinkedHashSet<>(tuple.getT1());
                    combined.addAll(tuple.getT2());
                    return combined.stream().limit(maxListings).toList();
                })
                .timeout(java.time.Duration.ofSeconds(10))
                .onErrorReturn(List.of());
    }

    private Flux<String> fetchMatchingSitemapUrls(String sitemapUrl, List<String> tokens, int depth) {
        if (sitemapUrl == null || depth > 1 || sitemapUrl.endsWith(".gz")) {
            return Flux.empty();
        }
        return pageFetcher.fetchPlainText(sitemapUrl)
                .flatMapMany(xml -> {
                    if (xml == null || xml.isBlank()) {
                        return Flux.empty();
                    }
                    List<String> locs = com.pricecompare.pricecompare_backend.discovery.WebsiteDiscoveryEngine.extractXmlLocs(xml);
                    if (xml.contains("<sitemapindex")) {
                        List<String> children = locs.stream()
                                .filter(u -> tokens.stream().anyMatch(u.toLowerCase(Locale.ROOT)::contains)
                                        || u.contains("prod") || u.contains("sku") || u.contains("leaf") || u.contains("pmcat"))
                                .limit(2)
                                .toList();
                        if (children.isEmpty()) children = locs.stream().limit(1).toList();
                        return Flux.fromIterable(children)
                                .flatMap(c -> fetchMatchingSitemapUrls(c, tokens, depth + 1), 2);
                    }
                    return Flux.fromIterable(locs.stream()
                            .filter(u -> tokens.isEmpty() || matchesQueryTokensStrongly(u, tokens))
                            .limit(15)
                            .toList());
                })
                .onErrorResume(e -> Flux.empty());
    }

    private static String extractOrigin(String url) {
        try {
            java.net.URI uri = java.net.URI.create(url);
            return (uri.getScheme() != null && uri.getHost() != null)
                    ? uri.getScheme() + "://" + uri.getHost()
                    : null;
        } catch (Exception e) {
            return null;
        }
    }

    private Mono<List<String>> fetchPaginatedListingUrls(
            String searchUrl,
            String encodedQuery,
            int page,
            int maxPages,
            int maxListings,
            Set<String> collected
    ) {
        if (searchUrl == null || page > maxPages || collected.size() >= maxListings) {
            return Mono.just(new ArrayList<>(collected));
        }
        return robotsTxtService.isAllowed(searchUrl)
                .flatMap(allowed -> {
                    if (!allowed) {
                        return Mono.just(new ArrayList<>(collected));
                    }
                    return pageFetcher.fetchHtml(searchUrl)
                            .flatMap(html -> {
                                for (HtmlDocumentParser.AnchorLink link : htmlParser.extractAnchors(html, searchUrl)) {
                                    if (supportsUrl(link.url()) && isProductListingUrl(link.url())) {
                                        collected.add(link.url());
                                        if (collected.size() >= maxListings) break;
                                    }
                                }
                                if (page >= maxPages || collected.size() >= maxListings) {
                                    return Mono.just(new ArrayList<>(collected));
                                }
                                String nextUrl = htmlParser.extractNextPageUrl(html, searchUrl);
                                if (nextUrl == null) {
                                    String candidateNext = buildSearchUrl(encodedQuery, page + 1);
                                    if (!candidateNext.equals(searchUrl)) {
                                        nextUrl = candidateNext;
                                    }
                                }
                                if (nextUrl == null) {
                                    return Mono.just(new ArrayList<>(collected));
                                }
                                return fetchPaginatedListingUrls(nextUrl, encodedQuery, page + 1, maxPages, maxListings, collected);
                            })
                            .switchIfEmpty(Mono.fromSupplier(() -> new ArrayList<>(collected)));
                });
    }

    @Override
    public Mono<List<ProviderProduct>> extractOffers(String listingUrl, DiscoveryRequest request) {
        if (!supportsUrl(listingUrl)) {
            log.debug("Unsupported website source '{}' for URL: {}", getSourceName(), listingUrl);
            return Mono.just(List.of());
        }
        long start = System.currentTimeMillis();
        String domain = ProviderUrlUtils.extractHostDomain(listingUrl);
        return robotsTxtService.isAllowed(listingUrl)
                .flatMap(allowed -> {
                    if (!allowed) {
                        websiteStore.recordDiagnostic(new DomainDiagnostic(
                                domain, getSourceName(), listingUrl, null, 0, 0,
                                DiscoveryDiagnosticStatus.ROBOTS_DISALLOWED, "Disallowed by robots.txt",
                                System.currentTimeMillis() - start));
                        return Mono.just(List.of());
                    }
                    return pageFetcher.fetchWithDiagnostics(listingUrl)
                            .map(outcome -> {
                                long elapsed = System.currentTimeMillis() - start;
                                if (!outcome.isUsable()) {
                                    websiteStore.recordDiagnostic(new DomainDiagnostic(
                                            domain, getSourceName(), listingUrl, outcome.httpStatus(), 1, 0,
                                            outcome.status(), outcome.reason(), elapsed));
                                    return List.<ProviderProduct>of();
                                }
                                List<ProviderProduct> parsed = parseOffersFromHtml(outcome.html(), listingUrl, request);
                                if (parsed.isEmpty()) {
                                    websiteStore.recordDiagnostic(new DomainDiagnostic(
                                            domain, getSourceName(), listingUrl, outcome.httpStatus(), 1, 0,
                                            DiscoveryDiagnosticStatus.EXTRACTION_FAILED, "No offers parsed from HTML", elapsed));
                                }
                                return parsed;
                            });
                });
    }

    @Override
    public Mono<DiscoveryResult> discoverAndExtract(DiscoveryRequest request) {
        if (request == null || request.query() == null || request.query().isBlank()) {
            return Mono.just(DiscoveryResult.failure(getSourceName(), "", "Discovery query is empty."));
        }

        Set<String> targetCandidates = new LinkedHashSet<>();
        if (request.targetUrls() != null) {
            for (String url : request.targetUrls()) {
                if (supportsUrl(url)) {
                    targetCandidates.add(url);
                }
            }
        }

        long start = System.currentTimeMillis();
        String primaryDomain = getSupportedDomains().stream().findFirst().orElse(getSourceName());

        return discoverListingUrls(request)
                .collectList()
                .flatMap(discovered -> {
                    Set<String> uniqueUrls = new LinkedHashSet<>(targetCandidates);
                    uniqueUrls.addAll(discovered);
                    List<String> urlList = new ArrayList<>(uniqueUrls);

                    if (urlList.isEmpty()) {
                        if (!supportsDirectSearchExtraction()) {
                            recordOutcome(List.of());
                            websiteStore.recordDiagnostic(new DomainDiagnostic(
                                    primaryDomain, getSourceName(), null, null, 0, 0,
                                    DiscoveryDiagnosticStatus.JAVASCRIPT_REQUIRED, "No SSR listing URLs; direct search skipped",
                                    System.currentTimeMillis() - start));
                            return Mono.just(new DiscoveryResult(
                                    getSourceName(), request.query(), List.of(), List.of(), Instant.now(), true, null
                            ));
                        }
                        // Also try extracting direct search-page offers only if robots.txt permits the search URL
                        String encoded = URLEncoder.encode(request.query().trim(), StandardCharsets.UTF_8);
                        String searchUrl = buildSearchUrl(encoded, 1);
                        return robotsTxtService.isAllowed(searchUrl)
                                .flatMap(allowed -> {
                                    if (!allowed) {
                                        websiteStore.recordDiagnostic(new DomainDiagnostic(
                                                primaryDomain, getSourceName(), searchUrl, null, 0, 0,
                                                DiscoveryDiagnosticStatus.ROBOTS_DISALLOWED, "Search URL disallowed by robots.txt",
                                                System.currentTimeMillis() - start));
                                        return Mono.just(List.<ProviderProduct>of());
                                    }
                                    return extractOffers(searchUrl, request);
                                })
                                .map(offers -> {
                                    List<ProviderProduct> filtered = filterQualityOffers(offers, request);
                                    recordOutcome(filtered);
                                    if (!offers.isEmpty() && filtered.isEmpty()) {
                                        websiteStore.recordDiagnostic(new DomainDiagnostic(
                                                primaryDomain, getSourceName(), searchUrl, 200, 1, 0,
                                                DiscoveryDiagnosticStatus.IRRELEVANT_RESULTS, "All extracted offers rejected as irrelevant",
                                                System.currentTimeMillis() - start));
                                    } else if (!filtered.isEmpty()) {
                                        websiteStore.recordDiagnostic(new DomainDiagnostic(
                                                primaryDomain, getSourceName(), searchUrl, 200, 1, filtered.size(),
                                                DiscoveryDiagnosticStatus.SUCCESS, null,
                                                System.currentTimeMillis() - start));
                                    }
                                    return new DiscoveryResult(
                                            getSourceName(),
                                            request.query(),
                                            filtered.isEmpty() ? List.of() : List.of(searchUrl),
                                            filtered,
                                            Instant.now(),
                                            true,
                                            null
                                    );
                                });
                    }

                    return Flux.fromIterable(urlList)
                            .flatMap(url -> extractOffers(url, request), 4)
                            .collectList()
                            .map(nested -> {
                                List<ProviderProduct> allOffers = new ArrayList<>();
                                for (List<ProviderProduct> batch : nested) {
                                    allOffers.addAll(batch);
                                }
                                List<ProviderProduct> filtered = filterQualityOffers(allOffers, request);
                                List<ProviderProduct> deduplicated = deduplicateOffers(filtered);
                                recordOutcome(deduplicated);
                                if (!allOffers.isEmpty() && deduplicated.isEmpty()) {
                                    websiteStore.recordDiagnostic(new DomainDiagnostic(
                                            primaryDomain, getSourceName(), urlList.get(0), 200, urlList.size(), 0,
                                            DiscoveryDiagnosticStatus.IRRELEVANT_RESULTS, "Extracted offers filtered out by quality/relevance rules",
                                            System.currentTimeMillis() - start));
                                } else if (!deduplicated.isEmpty()) {
                                    websiteStore.recordDiagnostic(new DomainDiagnostic(
                                            primaryDomain, getSourceName(), urlList.get(0), 200, urlList.size(), deduplicated.size(),
                                            DiscoveryDiagnosticStatus.SUCCESS, null,
                                            System.currentTimeMillis() - start));
                                }
                                return new DiscoveryResult(
                                        getSourceName(),
                                        request.query(),
                                        urlList,
                                        deduplicated,
                                        Instant.now(),
                                        true,
                                        null
                                );
                            });
                })
                .onErrorResume(error -> {
                    websiteStore.recordFailure(primaryDomain, error.getMessage());
                    websiteStore.recordDiagnostic(new DomainDiagnostic(
                            primaryDomain, getSourceName(), null, null, 0, 0,
                            DiscoveryDiagnosticStatus.EXTRACTION_FAILED, error.getMessage(),
                            System.currentTimeMillis() - start));
                    return Mono.just(DiscoveryResult.failure(getSourceName(), request.query(), error.getMessage()));
                });
    }

    protected List<ProviderProduct> filterQualityOffers(List<ProviderProduct> offers, DiscoveryRequest request) {
        if (offers == null || offers.isEmpty()) {
            return List.of();
        }
        List<String> queryTokens = (request == null || request.query() == null)
                ? List.of()
                : java.util.Arrays.stream(request.query().toLowerCase(Locale.ROOT).split("[^a-z0-9]+"))
                        .filter(t -> t.length() >= 2)
                        .distinct()
                        .toList();

        List<ProviderProduct> kept = new ArrayList<>();
        for (ProviderProduct offer : offers) {
            if (isQualityRelevantOffer(offer, queryTokens)) {
                kept.add(offer);
            }
        }
        return kept;
    }

    protected boolean isQualityRelevantOffer(ProviderProduct offer, List<String> queryTokens) {
        if (offer == null || offer.productTitle() == null || offer.productTitle().isBlank()) {
            return false;
        }
        String title = offer.productTitle().trim();
        String titleLower = title.toLowerCase(Locale.ROOT);
        if (titleLower.equals("amazon")
                || titleLower.equals("flipkart")
                || titleLower.equals("brands")
                || titleLower.startsWith("support |")
                || titleLower.contains("page not found")
                || titleLower.contains("404")
                || titleLower.startsWith("get best quote")) {
            return false;
        }
        if (queryTokens == null || queryTokens.isEmpty()) {
            return true;
        }
        StringBuilder haystack = new StringBuilder(title);
        if (offer.productUrl() != null) haystack.append(' ').append(offer.productUrl());
        if (offer.description() != null) haystack.append(' ').append(offer.description());
        if (offer.specifications() != null) {
            offer.specifications().forEach((k, v) -> haystack.append(' ').append(k).append(' ').append(v));
        }
        return matchesQueryTokensStrongly(haystack.toString(), queryTokens);
    }

    protected static boolean matchesQueryTokensStrongly(String text, List<String> tokens) {
        if (text == null || text.isBlank() || tokens == null || tokens.isEmpty()) {
            return false;
        }
        Set<String> textTokens = new java.util.HashSet<>(
                java.util.Arrays.asList(text.toLowerCase(Locale.ROOT).split("[^a-z0-9]+"))
        );
        int totalMatches = 0;
        int nonNumericMatches = 0;
        for (String token : tokens) {
            if (textTokens.contains(token)) {
                totalMatches++;
                if (!token.chars().allMatch(Character::isDigit)) {
                    nonNumericMatches++;
                }
            }
        }
        int requiredMatches = tokens.size() >= 3 ? 2 : 1;
        return totalMatches >= requiredMatches && nonNumericMatches >= 1;
    }

    protected List<ProviderProduct> deduplicateOffers(List<ProviderProduct> offers) {
        if (offers == null || offers.isEmpty()) {
            return List.of();
        }
        Map<String, ProviderProduct> deduped = new LinkedHashMap<>();
        for (ProviderProduct offer : offers) {
            String seller = offer.merchantName() == null ? "unknown" : offer.merchantName().trim().toLowerCase(Locale.ROOT);
            String title = offer.productTitle() == null ? "" : offer.productTitle().trim().toLowerCase(Locale.ROOT);
            String url = offer.productUrl() == null ? "" : offer.productUrl().trim().toLowerCase(Locale.ROOT);
            String key = seller + "|" + title + "|" + url;
            deduped.putIfAbsent(key, offer);
        }
        return List.copyOf(deduped.values());
    }

    protected List<ProviderProduct> parseOffersFromHtml(String html, String pageUrl, DiscoveryRequest request) {
        if (html == null || html.isBlank()) {
            return List.of();
        }
        String countryCode = request != null ? request.countryCode() : "in";

        List<ProviderProduct> siteSpecific = extractSiteSpecificOffers(html, pageUrl, request);
        if (!siteSpecific.isEmpty()) {
            return siteSpecific.stream()
                    .map(p -> offerNormalizer.normalize(p, countryCode))
                    .toList();
        }

        List<ProviderProduct> jsonLd = htmlParser.extractJsonLdProducts(html, pageUrl, getSourceName());
        if (!jsonLd.isEmpty()) {
            Map<String, String> tableSpecs = htmlParser.extractSpecifications(html);
            return jsonLd.stream()
                    .map(p -> mergeSpecs(p, tableSpecs))
                    .map(p -> offerNormalizer.normalize(p, countryCode))
                    .toList();
        }

        ProviderProduct generic = buildGenericHtmlProduct(html, pageUrl);
        if (generic != null) {
            return List.of(offerNormalizer.normalize(generic, countryCode));
        }
        return List.of();
    }

    /**
     * Subclasses may override to extract site-specific seller cards or embedded JSON offers.
     */
    protected List<ProviderProduct> extractSiteSpecificOffers(String html, String pageUrl, DiscoveryRequest request) {
        return List.of();
    }

    protected ProviderProduct buildGenericHtmlProduct(String html, String pageUrl) {
        String title = htmlParser.extractTitle(html);
        if (title == null || title.isBlank()) {
            return null;
        }
        BigDecimal price = htmlParser.extractMetaOrVisiblePrice(html);
        OfferAvailability availability = htmlParser.extractAvailability(html);
        String desc = htmlParser.extractDescription(html);
        String imageUrl = htmlParser.extractImageUrl(html);
        Map<String, String> specs = htmlParser.extractSpecifications(html);
        String domain = ProviderUrlUtils.extractHostDomain(pageUrl);
        String stockNote = SupplierProcurementUtils.sanitizeStockNote(desc);

        return new ProviderProduct(
                title,
                "UNKNOWN",
                domain,
                null,
                price,
                null,
                "INR",
                pageUrl,
                imageUrl,
                null,
                getSourceName(),
                availability,
                desc,
                stockNote,
                specs
        );
    }

    protected ProviderProduct mergeSpecs(ProviderProduct base, Map<String, String> extraSpecs) {
        if (extraSpecs == null || extraSpecs.isEmpty()) {
            return base;
        }
        Map<String, String> merged = new LinkedHashMap<>();
        if (base.specifications() != null) {
            merged.putAll(base.specifications());
        }
        extraSpecs.forEach(merged::putIfAbsent);
        return new ProviderProduct(
                base.productTitle(),
                base.merchantName(),
                base.merchantDomain(),
                base.providerProductId(),
                base.price(),
                base.originalPrice(),
                base.currency(),
                base.productUrl(),
                base.imageUrl(),
                base.deliveryInformation(),
                base.providerName(),
                base.availability(),
                base.description(),
                base.stockNote(),
                Map.copyOf(merged)
        );
    }

    private void recordOutcome(List<ProviderProduct> offers) {
        String primaryDomain = getSupportedDomains().stream().findFirst().orElse(getSourceName());
        if (offers.isEmpty()) {
            websiteStore.recordFailure(primaryDomain, "No offers extracted");
        } else {
            List<String> urls = offers.stream()
                    .map(ProviderProduct::productUrl)
                    .filter(u -> u != null && !u.isBlank())
                    .toList();
            websiteStore.recordSuccess(primaryDomain, urls);
        }
    }
}
