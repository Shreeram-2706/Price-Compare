package com.pricecompare.pricecompare_backend.adapters;

import com.pricecompare.pricecompare_backend.config.VendorAdapterProperties;
import com.pricecompare.pricecompare_backend.discovery.DiscoveredWebsiteStore;
import com.pricecompare.pricecompare_backend.discovery.DiscoveryDiagnosticStatus;
import com.pricecompare.pricecompare_backend.discovery.DiscoveryRequest;
import com.pricecompare.pricecompare_backend.discovery.DiscoveryResult;
import com.pricecompare.pricecompare_backend.discovery.DomainDiagnostic;
import com.pricecompare.pricecompare_backend.discovery.WebsiteDiscoveryEngine;
import com.pricecompare.pricecompare_backend.enums.OfferAvailability;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderProduct;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderUrlUtils;
import com.pricecompare.pricecompare_backend.integration.provider.VendorDomainUtils;
import com.pricecompare.pricecompare_backend.normalization.OfferNormalizer;
import com.pricecompare.pricecompare_backend.scraping.HtmlDocumentParser;
import com.pricecompare.pricecompare_backend.scraping.HttpPageFetcher;
import com.pricecompare.pricecompare_backend.scraping.RobotsTxtService;
import com.pricecompare.pricecompare_backend.service.SupplierProcurementUtils;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Fallback adapter for independent Indian dealer and vendor websites discovered
 * by WebsiteDiscoveryEngine that are not covered by the 14 marketplace adapters.
 */
@Component
@Order(Ordered.LOWEST_PRECEDENCE)
public class IndependentVendorAdapter implements VendorSourceAdapter {

    private static final Set<String> MARKETPLACE_DOMAINS = Set.of(
            "indiamart.com", "tradeindia.com", "exportersindia.com", "moglix.com",
            "industrybuying.com", "lntsufin.com", "amazon.in", "flipkart.com",
            "croma.com", "reliancedigital.in", "jiomart.com", "meesho.com",
            "snapdeal.com", "vijaysales.com"
    );

    private final HttpPageFetcher pageFetcher;
    private final HtmlDocumentParser htmlParser;
    private final RobotsTxtService robotsTxtService;
    private final OfferNormalizer offerNormalizer;
    private final DiscoveredWebsiteStore websiteStore;
    private final VendorAdapterProperties properties;

    public IndependentVendorAdapter(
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

    @Override
    public String getSourceName() {
        return "Independent Vendors";
    }

    @Override
    public boolean isEnabled() {
        return properties == null || properties.isWebDiscoveryEnabled();
    }

    @Override
    public boolean supportsUrl(String url) {
        if (url == null || url.isBlank()) return false;
        String domain = ProviderUrlUtils.extractHostDomain(url);
        if (domain == null || VendorDomainUtils.isNonVendorDomain(domain)) return false;
        if (WebsiteDiscoveryEngine.isInformationalOrNonCommerceUrl(url, domain)) return false;
        String lower = domain.toLowerCase(Locale.ROOT);
        for (String mp : MARKETPLACE_DOMAINS) {
            if (lower.equals(mp) || lower.endsWith("." + mp)) {
                return false;
            }
        }
        return offerNormalizer.isAcceptableVendorUrl(url);
    }

    @Override
    public Flux<String> discoverListingUrls(DiscoveryRequest request) {
        if (request == null || request.targetUrls() == null) return Flux.empty();
        Set<String> urls = new LinkedHashSet<>();
        for (String u : request.targetUrls()) {
            if (supportsUrl(u)) {
                urls.add(u);
                if (urls.size() >= 10) break;
            }
        }
        return Flux.fromIterable(urls);
    }

    @Override
    public Mono<List<ProviderProduct>> extractOffers(String listingUrl, DiscoveryRequest request) {
        if (!supportsUrl(listingUrl)) return Mono.just(List.of());
        long start = System.currentTimeMillis();
        String domain = ProviderUrlUtils.extractHostDomain(listingUrl);

        return robotsTxtService.isAllowed(listingUrl)
                .flatMap(allowed -> {
                    if (!allowed) {
                        websiteStore.recordDiagnostic(new DomainDiagnostic(
                                domain, getSourceName(), listingUrl, null, 0, 0,
                                DiscoveryDiagnosticStatus.ROBOTS_DISALLOWED, "Disallowed by robots.txt",
                                System.currentTimeMillis() - start));
                        return Mono.just(List.<ProviderProduct>of());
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
                                List<ProviderProduct> extracted = parseIndependentPage(outcome.html(), listingUrl, request);
                                DiscoveryDiagnosticStatus st = extracted.isEmpty()
                                        ? DiscoveryDiagnosticStatus.IRRELEVANT_RESULTS
                                        : DiscoveryDiagnosticStatus.SUCCESS;
                                websiteStore.recordDiagnostic(new DomainDiagnostic(
                                        domain, getSourceName(), listingUrl, outcome.httpStatus(), 1, extracted.size(),
                                        st, extracted.isEmpty() ? "No relevant product offers extracted" : null, elapsed));
                                return extracted;
                            });
                });
    }

    @Override
    public Mono<DiscoveryResult> discoverAndExtract(DiscoveryRequest request) {
        if (request == null || request.query() == null || request.query().isBlank()) {
            return Mono.just(DiscoveryResult.failure(getSourceName(), "", "Query is empty"));
        }
        return discoverListingUrls(request)
                .collectList()
                .flatMap(urls -> {
                    if (urls.isEmpty()) {
                        return Mono.just(new DiscoveryResult(getSourceName(), request.query(), List.of(), List.of(), Instant.now(), true, null));
                    }
                    return Flux.fromIterable(urls)
                            .flatMap(u -> extractOffers(u, request), 4)
                            .collectList()
                            .map(nested -> {
                                List<ProviderProduct> all = new ArrayList<>();
                                for (List<ProviderProduct> batch : nested) {
                                    all.addAll(batch);
                                }
                                return new DiscoveryResult(getSourceName(), request.query(), urls, all, Instant.now(), true, null);
                            });
                });
    }

    private List<ProviderProduct> parseIndependentPage(String html, String pageUrl, DiscoveryRequest request) {
        String countryCode = request != null ? request.countryCode() : "in";
        List<String> queryTokens = (request == null || request.query() == null)
                ? List.of()
                : java.util.Arrays.stream(request.query().toLowerCase(Locale.ROOT).split("[^a-z0-9]+"))
                        .filter(t -> t.length() >= 2).distinct().toList();

        List<ProviderProduct> jsonLd = htmlParser.extractJsonLdProducts(html, pageUrl, getSourceName());
        List<ProviderProduct> candidates = new ArrayList<>();
        if (!jsonLd.isEmpty()) {
            for (ProviderProduct p : jsonLd) {
                candidates.add(offerNormalizer.normalize(p, countryCode));
            }
        } else {
            String title = htmlParser.extractTitle(html);
            BigDecimal price = htmlParser.extractMetaOrVisiblePrice(html);
            if (title != null && !title.isBlank() && price != null) {
                String domain = ProviderUrlUtils.extractHostDomain(pageUrl);
                String desc = htmlParser.extractDescription(html);
                OfferAvailability avail = htmlParser.extractAvailability(html);
                Map<String, String> specs = htmlParser.extractSpecifications(html);
                ProviderProduct generic = new ProviderProduct(
                        title, "UNKNOWN", domain, null, price, null, "INR",
                        pageUrl, htmlParser.extractImageUrl(html), null,
                        domain != null ? VendorDomainUtils.resolveIndianRetailerName(domain) : getSourceName(),
                        avail, desc, SupplierProcurementUtils.sanitizeStockNote(desc), specs
                );
                candidates.add(offerNormalizer.normalize(generic, countryCode));
            }
        }

        List<ProviderProduct> relevant = new ArrayList<>();
        for (ProviderProduct c : candidates) {
            if (AbstractMarketplaceAdapter.matchesQueryTokensStrongly(
                    (c.productTitle() != null ? c.productTitle() : "") + " " + (c.description() != null ? c.description() : ""),
                    queryTokens)) {
                relevant.add(c);
            }
        }
        return relevant;
    }
}
