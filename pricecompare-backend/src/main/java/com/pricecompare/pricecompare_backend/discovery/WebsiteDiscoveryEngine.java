package com.pricecompare.pricecompare_backend.discovery;

import com.pricecompare.pricecompare_backend.config.VendorAdapterProperties;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderUrlUtils;
import com.pricecompare.pricecompare_backend.integration.provider.VendorDomainUtils;
import com.pricecompare.pricecompare_backend.normalization.OfferNormalizer;
import com.pricecompare.pricecompare_backend.scraping.HtmlDocumentParser;
import com.pricecompare.pricecompare_backend.scraping.HttpPageFetcher;
import com.pricecompare.pricecompare_backend.scraping.RobotsTxtService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Multi-source public website discovery engine.
 * Combines:
 * 1. Public web search (Bing with ck/a Base64 decoding, DuckDuckGo HTML with uddg decoding)
 * 2. Robots-permitted XML sitemaps and robots.txt Sitemap directives
 * 3. Allowed category/directory pages, public RSS/Atom feeds, and seller outbound links
 * Removes duplicate URLs/domains, filters non-vendor sites, and tracks discovery outcomes.
 */
@Component
public class WebsiteDiscoveryEngine {

    private static final Logger log = LoggerFactory.getLogger(WebsiteDiscoveryEngine.class);
    private static final Pattern DDG_UDDG_PATTERN = Pattern.compile("[?&]uddg=([^&]+)");
    private static final Pattern BING_CK_U_PATTERN = Pattern.compile("[?&]u=([^&]+)");
    private static final Pattern XML_LOC_PATTERN = Pattern.compile("(?is)<loc>(.*?)</loc>");
    private static final Pattern FEED_LINK_PATTERN = Pattern.compile(
            "(?is)<link[^>]+rel=[\"']alternate[\"'][^>]+type=[\"']application/(?:rss|atom)\\+xml[\"'][^>]+href=[\"']([^\"']+)[\"']"
    );
    private static final Pattern FEED_ITEM_LINK_PATTERN = Pattern.compile(
            "(?is)<(?:item|entry)[^>]*>.*?<link[^>]*(?:href=[\"']([^\"']+)[\"']|>([^<]+)</link>)"
    );

    private static final List<String> SITEMAP_DISCOVERY_SITES = List.of(
            "https://dir.indiamart.com",
            "https://www.tradeindia.com",
            "https://www.exportersindia.com",
            "https://www.moglix.com",
            "https://www.industrybuying.com",
            "https://www.vijaysales.com"
    );

    private static final Set<String> NON_COMMERCE_DOMAINS = Set.of(
            "wikipedia.org", "paper-size.com", "papersizes.org", "papersizes.us", "papersizes.io",
            "adobe.com", "carwale.com", "wa.me", "whatsapp.com", "quora.com", "reddit.com",
            "pinterest.com", "linkedin.com", "facebook.com", "instagram.com", "youtube.com"
    );

    private static final List<String> ALLOWED_CATEGORY_ENTRY_URLS = List.of(
            "https://dir.indiamart.com/",
            "https://dir.indiamart.com/impcat/a4-size-copier-paper.html",
            "https://www.tradeindia.com/manufacturers/",
            "https://www.exportersindia.com/indian-manufacturers/",
            "https://www.moglix.com/",
            "https://www.industrybuying.com/"
    );

    private final HttpPageFetcher pageFetcher;
    private final HtmlDocumentParser htmlParser;
    private final RobotsTxtService robotsTxtService;
    private final OfferNormalizer offerNormalizer;
    private final DiscoveredWebsiteStore websiteStore;
    private final VendorAdapterProperties properties;

    public WebsiteDiscoveryEngine(
            HttpPageFetcher pageFetcher,
            HtmlDocumentParser htmlParser,
            OfferNormalizer offerNormalizer,
            DiscoveredWebsiteStore websiteStore,
            VendorAdapterProperties properties
    ) {
        this(pageFetcher, htmlParser, null, offerNormalizer, websiteStore, properties);
    }

    @Autowired
    public WebsiteDiscoveryEngine(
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

    public Mono<Map<String, List<String>>> discoverUrlsByDomain(DiscoveryRequest request) {
        if (request == null || request.query() == null || request.query().isBlank()) {
            return Mono.just(Map.of());
        }
        if (properties != null && !properties.isWebDiscoveryEnabled()) {
            return Mono.just(Map.of());
        }

        String rawQuery = request.query().trim();
        String encodedQuery = URLEncoder.encode(rawQuery + " buy online India price", StandardCharsets.UTF_8);
        String encodedInDealerQuery = URLEncoder.encode(rawQuery + " site:.in price", StandardCharsets.UTF_8);
        String ddgUrl = "https://html.duckduckgo.com/html/?q=" + encodedQuery;
        String bingUrl = "https://www.bing.com/search?q=" + encodedQuery + "&cc=in";
        String bingInUrl = "https://www.bing.com/search?q=" + encodedInDealerQuery + "&cc=in";

        Mono<List<String>> ddgMono = discoverFromPublicSource("duckduckgo", ddgUrl);
        Mono<List<String>> bingMono = discoverFromPublicSource("bing", bingUrl);
        Mono<List<String>> bingInMono = discoverFromPublicSource("bing-in", bingInUrl);
        Mono<List<String>> sitemapMono = robotsTxtService != null
                ? discoverFromSitemaps(rawQuery)
                : Mono.just(List.of());
        Mono<List<String>> categoryAndFeedMono = robotsTxtService != null
                ? discoverFromAllowedCategoriesAndFeeds(rawQuery)
                : Mono.just(List.of());

        return Flux.merge(ddgMono, bingMono, bingInMono, sitemapMono, categoryAndFeedMono)
                .collectList()
                .map(lists -> {
                    Set<String> deduplicatedUrls = new LinkedHashSet<>();
                    for (List<String> list : lists) {
                        for (String candidate : list) {
                            String normalized = normalizeCandidateUrl(candidate);
                            if (normalized != null && offerNormalizer.isAcceptableVendorUrl(normalized)) {
                                deduplicatedUrls.add(normalized);
                            }
                        }
                    }

                    Map<String, List<String>> byDomain = new LinkedHashMap<>();
                    for (String url : deduplicatedUrls) {
                        String domain = ProviderUrlUtils.extractHostDomain(url);
                        if (domain != null && !VendorDomainUtils.isNonVendorDomain(domain)) {
                            byDomain.computeIfAbsent(domain.toLowerCase(Locale.ROOT), k -> new ArrayList<>()).add(url);
                        }
                    }

                    byDomain.forEach(websiteStore::recordSuccess);
                    log.info("WebsiteDiscoveryEngine discovered {} unique URL(s) across {} vendor domain(s) for query '{}'",
                            deduplicatedUrls.size(), byDomain.size(), request.query());
                    return byDomain;
                });
    }

    private Mono<List<String>> discoverFromPublicSource(String sourceLabel, String searchUrl) {
        return pageFetcher.fetchHtml(searchUrl)
                .map(html -> extractCandidateUrlsFromSearchHtml(html, searchUrl))
                .doOnNext(urls -> {
                    if (urls.isEmpty()) {
                        websiteStore.recordFailure(sourceLabel, "No candidate URLs parsed");
                    } else {
                        websiteStore.recordSuccess(sourceLabel, urls);
                    }
                })
                .defaultIfEmpty(List.of());
    }

    public Mono<List<String>> discoverFromSitemaps(String query) {
        if (robotsTxtService == null || query == null || query.isBlank()) {
            return Mono.just(List.of());
        }
        List<String> tokens = extractQueryTokens(query);
        return Flux.fromIterable(SITEMAP_DISCOVERY_SITES)
                .flatMap(site -> robotsTxtService.getSitemapUrls(site)
                        .flatMapMany(Flux::fromIterable)
                        .take(2)
                        .flatMap(sitemapUrl -> fetchAndParseSitemap(sitemapUrl, tokens, 0))
                        .take(15), 3)
                .collectList()
                .timeout(Duration.ofSeconds(8))
                .onErrorReturn(List.of());
    }

    private Flux<String> fetchAndParseSitemap(String sitemapUrl, List<String> tokens, int depth) {
        if (sitemapUrl == null || depth > 1 || sitemapUrl.endsWith(".gz")) {
            return Flux.empty();
        }
        return pageFetcher.fetchPlainText(sitemapUrl)
                .flatMapMany(xml -> {
                    if (xml == null || xml.isBlank()) {
                        return Flux.empty();
                    }
                    List<String> locs = extractXmlLocs(xml);
                    if (xml.contains("<sitemapindex")) {
                        List<String> childSitemaps = locs.stream()
                                .filter(u -> matchesAnyToken(u, tokens) || u.contains("prod") || u.contains("sku") || u.contains("cat") || u.contains("pmcat"))
                                .limit(2)
                                .toList();
                        if (childSitemaps.isEmpty()) {
                            childSitemaps = locs.stream().limit(1).toList();
                        }
                        return Flux.fromIterable(childSitemaps)
                                .flatMap(child -> fetchAndParseSitemap(child, tokens, depth + 1), 2);
                    }
                    List<String> matchingUrls = locs.stream()
                            .filter(u -> matchesAnyToken(u, tokens))
                            .limit(10)
                            .toList();
                    return Flux.fromIterable(matchingUrls)
                            .filterWhen(u -> robotsTxtService.isAllowed(u).onErrorReturn(false));
                })
                .onErrorResume(e -> Flux.empty());
    }

    public Mono<List<String>> discoverFromAllowedCategoriesAndFeeds(String query) {
        if (robotsTxtService == null || query == null || query.isBlank()) {
            return Mono.just(List.of());
        }
        List<String> tokens = extractQueryTokens(query);
        return Flux.fromIterable(ALLOWED_CATEGORY_ENTRY_URLS)
                .filterWhen(url -> robotsTxtService.isAllowed(url).onErrorReturn(false))
                .flatMap(entryUrl -> pageFetcher.fetchHtml(entryUrl)
                        .flatMapMany(html -> {
                            Set<String> found = new LinkedHashSet<>();
                            // 1. Category & seller outbound links matching query tokens
                            for (HtmlDocumentParser.AnchorLink link : htmlParser.extractAnchors(html, entryUrl)) {
                                String normalized = normalizeCandidateUrl(link.url());
                                if (normalized == null || !offerNormalizer.isAcceptableVendorUrl(normalized)) {
                                    continue;
                                }
                                String combinedText = (normalized + " " + (link.text() != null ? link.text() : "")).toLowerCase(Locale.ROOT);
                                if (matchesAnyToken(combinedText, tokens)) {
                                    found.add(normalized);
                                }
                            }
                            // 2. Public RSS/Atom feeds linked in HTML
                            List<String> feedUrls = extractFeedUrls(html, entryUrl);
                            Flux<String> feedItemsFlux = Flux.fromIterable(feedUrls)
                                    .take(2)
                                    .filterWhen(f -> robotsTxtService.isAllowed(f).onErrorReturn(false))
                                    .flatMap(pageFetcher::fetchPlainText)
                                    .flatMapIterable(feedXml -> extractFeedItemLinks(feedXml, tokens));

                            return Flux.concat(Flux.fromIterable(found), feedItemsFlux)
                                    .distinct()
                                    .take(10)
                                    .filterWhen(u -> robotsTxtService.isAllowed(u).onErrorReturn(false));
                        }), 3)
                .collectList()
                .timeout(Duration.ofSeconds(8))
                .onErrorReturn(List.of());
    }

    public List<String> extractCandidateUrlsFromSearchHtml(String html, String baseUrl) {
        if (html == null || html.isBlank()) {
            return List.of();
        }
        Set<String> urls = new LinkedHashSet<>();
        for (HtmlDocumentParser.AnchorLink link : htmlParser.extractAnchors(html, baseUrl)) {
            String normalized = normalizeCandidateUrl(link.url());
            if (normalized != null && offerNormalizer.isAcceptableVendorUrl(normalized)) {
                urls.add(normalized);
            }
        }
        return new ArrayList<>(urls);
    }

    public String normalizeCandidateUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return null;
        }
        String url = rawUrl.trim().replace("&amp;", "&");
        if (url.contains("duckduckgo.com/l/?") || url.contains("uddg=")) {
            Matcher m = DDG_UDDG_PATTERN.matcher(url);
            if (m.find()) {
                url = URLDecoder.decode(m.group(1), StandardCharsets.UTF_8);
            }
        } else if (url.contains("bing.com/ck/a")) {
            Matcher m = BING_CK_U_PATTERN.matcher(url);
            if (m.find()) {
                String encoded = m.group(1);
                if (encoded.startsWith("a1") && encoded.length() > 2) {
                    try {
                        byte[] decodedBytes = Base64.getUrlDecoder().decode(encoded.substring(2));
                        url = new String(decodedBytes, StandardCharsets.UTF_8);
                    } catch (IllegalArgumentException ignored) {
                        return null;
                    }
                }
            }
        }
        String resolved = ProviderUrlUtils.resolveDirectVendorUrl(url);
        if (resolved == null) {
            return null;
        }
        String domain = ProviderUrlUtils.extractHostDomain(resolved);
        if (domain == null
                || domain.contains("duckduckgo.com")
                || domain.contains("bing.com")
                || domain.contains("microsoft.com")
                || domain.contains("google.")
                || isInformationalOrNonCommerceUrl(resolved, domain)) {
            return null;
        }
        return resolved;
    }

    public static boolean isInformationalOrNonCommerceUrl(String url, String domain) {
        if (domain != null) {
            String d = domain.toLowerCase(Locale.ROOT);
            for (String blocked : NON_COMMERCE_DOMAINS) {
                if (d.equals(blocked) || d.endsWith("." + blocked)) {
                    return true;
                }
            }
        }
        if (url != null) {
            String lower = url.toLowerCase(Locale.ROOT);
            return lower.contains("/tech-insights/")
                    || lower.contains("/wiki/")
                    || lower.contains("/blog/")
                    || lower.contains("/faqs")
                    || lower.contains("/about-us");
        }
        return false;
    }

    public static List<String> extractXmlLocs(String xml) {
        List<String> locs = new ArrayList<>();
        if (xml == null || xml.isBlank()) return locs;
        Matcher m = XML_LOC_PATTERN.matcher(xml);
        while (m.find() && locs.size() < 500) {
            String loc = m.group(1).trim().replace("&amp;", "&");
            if (loc.startsWith("http://") || loc.startsWith("https://")) {
                locs.add(loc);
            }
        }
        return locs;
    }

    static List<String> extractFeedUrls(String html, String baseUrl) {
        List<String> feeds = new ArrayList<>();
        if (html == null || html.isBlank()) return feeds;
        Matcher m = FEED_LINK_PATTERN.matcher(html);
        while (m.find() && feeds.size() < 3) {
            String resolved = HtmlDocumentParser.resolveUrl(baseUrl, m.group(1).replace("&amp;", "&"));
            if (resolved != null) feeds.add(resolved);
        }
        return feeds;
    }

    static List<String> extractFeedItemLinks(String xml, List<String> tokens) {
        List<String> links = new ArrayList<>();
        if (xml == null || xml.isBlank()) return links;
        Matcher m = FEED_ITEM_LINK_PATTERN.matcher(xml);
        while (m.find() && links.size() < 20) {
            String link = m.group(1) != null ? m.group(1).trim() : (m.group(2) != null ? m.group(2).trim() : "");
            if ((link.startsWith("http://") || link.startsWith("https://")) && matchesAnyToken(link, tokens)) {
                links.add(link);
            }
        }
        return links;
    }

    private static List<String> extractQueryTokens(String query) {
        return Arrays.stream(query.toLowerCase(Locale.ROOT).split("[^a-z0-9]+"))
                .filter(t -> t.length() >= 2)
                .distinct()
                .toList();
    }

    private static boolean matchesAnyToken(String text, List<String> tokens) {
        if (text == null || text.isBlank() || tokens.isEmpty()) return false;
        Set<String> textTokens = new java.util.HashSet<>(
                Arrays.asList(text.toLowerCase(Locale.ROOT).split("[^a-z0-9]+"))
        );
        int nonNumericMatches = 0;
        int totalMatches = 0;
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
}
