package com.pricecompare.pricecompare_backend.service;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.pricecompare.pricecompare_backend.enums.OfferAvailability;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderProduct;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderSearchResult;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderUrlUtils;

import io.netty.resolver.DefaultAddressResolverGroup;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;

import java.math.BigDecimal;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;


@Service
public class DirectPageEnrichmentService {
    private static final Logger log = LoggerFactory.getLogger(DirectPageEnrichmentService.class);

    private static final int MAX_URLS_PER_SEARCH = 100;
    private static final int MAX_DESCRIPTION_LENGTH = 900;
    private static final int MAX_SPEC_COUNT = 16;
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(5);
    private static final String BROWSER_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

    private static final Pattern JSON_LD_PATTERN = Pattern.compile("<script[^>]*type=[\"']application/ld\\+json[\"'][^>]*>(.*?)</script>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    private static final Pattern META_AVAILABILITY_PATTERN = Pattern.compile("<meta[^>]+(?:property|name)=[\"'](?:product:availability|og:availability|availability)[\"'][^>]+content=[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);

    private static final Pattern MICRODATA_AVAILABILITY_PATTERN = Pattern.compile("itemprop=[\"']availability[\"'][^>]+(?:href|content)=[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);

    private static final Pattern OG_IMAGE_PATTERN = Pattern.compile("<meta[^>]+(?:(?:property|name)=[\"'](?:og:image(?::secure_url|:url)?|twitter:image(?::src)?)[\"'][^>]+content=[\"']([^\"']+)[\"']|content=[\"']([^\"']+)[\"'][^>]+(?:property|name)=[\"'](?:og:image(?::secure_url|:url)?|twitter:image(?::src)?)[\"'])", Pattern.CASE_INSENSITIVE);

    private static final Pattern LINK_IMAGE_SRC_PATTERN = Pattern.compile("<link[^>]+rel=[\"']image_src[\"'][^>]+href=[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);

    private static final Pattern IMG_ATTR_IMAGE_PATTERN = Pattern.compile("<img[^>]+(?:data-old-hires=|id=[\"']landingImage[\"'][^>]*src=|itemprop=[\"']image[\"'][^>]*src=)[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);

    private static final Pattern META_DESCRIPTION_PATTERN = Pattern.compile("<meta[^>]+(?:name|property)=[\"'](?:description|og:description)[\"'][^>]+content=[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);

    private static final Pattern META_PRICE_PATTERN = Pattern.compile("<meta[^>]+(?:property|name)=[\"'](?:product:price:amount|og:price:amount)[\"'][^>]+content=[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);

    private static final Pattern META_CURRENCY_PATTERN = Pattern.compile("<meta[^>]+(?:property|name)=[\"'](?:product:price:currency|og:price:currency)[\"'][^>]+content=[\"']([^\"']+)[\"']",Pattern.CASE_INSENSITIVE);

    private static final Pattern MICRODATA_PRICE_PATTERN = Pattern.compile("itemprop=[\"']price[\"'][^>]+content=[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE);

    private static final Pattern INLINE_JSON_PRICE_PATTERN = Pattern.compile("\"(?:selling_?[pP]rice|final_?[pP]rice|offer_?[pP]rice|discounted_?[pP]rice|sale_?[pP]rice|special_?[pP]rice|deal_?[pP]rice|mrp_?[pP]rice)\"\\s*:\\s*\"?([1-9][0-9]{1,7}(?:\\.[0-9]{1,2})?)\"?");

    private static final Pattern HTML_INR_PRICE_PATTERN = Pattern.compile("(?:₹|Rs\\.?)\\s*([1-9][0-9,]{1,9}(?:\\.[0-9]{1,2})?)");

    private static final Pattern TABLE_ROW_PAIR_PATTERN = Pattern.compile("<tr[^>]*>\\s*<t[hd][^>]*>(.*?)</t[hd]>\\s*<td[^>]*>(.*?)</td>\\s*</tr>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    private static final Pattern DL_PAIR_PATTERN = Pattern.compile("<dt[^>]*>(.*?)</dt>\\s*<dd[^>]*>(.*?)</dd>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    private static final Pattern LI_COLON_PAIR_PATTERN = Pattern.compile("<li[^>]*>\\s*(?:<[^>]+>)*\\s*([A-Za-z][A-Za-z0-9 /&-]{1,35})\\s*:\\s*(?:</[^>]+>)*\\s*([^<]{2,90})\\s*</li>", Pattern.CASE_INSENSITIVE);

    private static final Pattern EXPECTED_DELIVERY_PATTERN = Pattern.compile(
            "\\b((?:free\\s+)?(?:delivery|get\\s+it|delivered|arrives)\\s+(?:by|on)\\s+(?:tomorrow|today|(?:mon|tue|wed|thu|fri|sat|sun)[a-z]*,?\\s*\\d{1,2}\\s+[a-z]{3,9}|\\d{1,2}\\s+[a-z]{3,9}(?:\\s+\\d{4})?)|(?:expected|estimated)\\s+delivery\\s*(?:date|time)?\\s*[:\\-]?\\s*[a-z0-9,\\-\\s]{3,35}|(?:delivers?|delivered|ships?)\\s+(?:in|within)\\s+\\d{1,2}(?:\\s*-\\s*\\d{1,2})?\\s+(?:business\\s+|working\\s+)?(?:days?|hours?|hrs)|(?:same|next)[- ]day\\s+delivery)\\b",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern DELIVERY_LOCATION_PATTERN = Pattern.compile(
            "\\b(pan[- ]india\\s+delivery|(?:ships|delivers|deliverable)\\s+(?:across|all\\s+over)\\s+india|delivery\\s+(?:available\\s+)?(?:in|to|across)\\s+[A-Za-z][A-Za-z\\s,]{2,32}|ships\\s+from\\s+[A-Za-z][A-Za-z\\s,]{2,28})\\b",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern STOCK_COUNT_PATTERN = Pattern.compile("(only\\s+[1-9]\\d{0,3}\\s+left\\s+in\\s+stock|\\b[1-9]\\d{0,3}\\s+left\\s+in\\s+stock|\\b[1-9]\\d{0,4}\\s+(?:units?|pcs?|pieces?|items?)\\s+(?:in\\s+stock|available)|(?:available\\s+stock|stock\\s+available|quantity\\s+available)\\s*[:=\\-]\\s*[1-9]\\d{0,4}(?:\\s*(?:units?|pcs?|pieces?|items?))?|in\\s+stock\\s*\\(\\s*[1-9]\\d{0,4}\\s*(?:units?|pcs?|pieces?|items?)?\\s*\\)|\\b(?:moq|min\\.?\\s*order(?:\\s*(?:qty|quantity))?)\\s*[:=\\-]\\s*[1-9]\\d{0,4}\\s+(?:pcs?|pieces?|units?|sets?|boxes?|cartons?|packs?|nos?)\\b|\\bminimum\\s+[1-9]\\d{0,4}\\s+(?:pcs?|pieces?|units?|sets?|boxes?|cartons?)\\b)", Pattern.CASE_INSENSITIVE);

    private static final Pattern POSITIVE_STOCK_COUNT_PATTERN = Pattern.compile("(only\\s+([1-9]\\d{0,3})\\s+left|([1-9]\\d{0,4})\\s+(?:left\\s+in\\s+stock|(?:units?|pcs?|pieces?|items?)\\s+(?:in\\s+stock|available))|(?:available\\s+stock|stock\\s+available|quantity\\s+available)\\s*[:\\-]?\\s*([1-9]\\d{0,4})|in\\s+stock\\s*\\(\\s*([1-9]\\d{0,4}))", Pattern.CASE_INSENSITIVE);

    private static final Pattern SCRIPT_OR_STYLE_PATTERN = Pattern.compile("<(?:script|style|noscript)[^>]*>.*?</(?:script|style|noscript)>", Pattern.CASE_INSENSITIVE | Pattern.DOTALL);

    private static final Pattern HTML_TAG_PATTERN = Pattern.compile("<[^>]+>");
    private static final Pattern MULTI_SPACE = Pattern.compile("\\s+");

    private final WebClient webClient;
    private final ObjectMapper objectMapper;
    private final boolean enabled;

    public DirectPageEnrichmentService(ObjectMapper objectMapper, @Value("${pricecompare.enrichment.direct-page.enabled:true}") boolean enabled) {
        HttpClient httpClient = HttpClient.create()
                .resolver(DefaultAddressResolverGroup.INSTANCE)
                .followRedirect(true)
                .responseTimeout(REQUEST_TIMEOUT);
        this.webClient = WebClient.builder()
                .clientConnector(new ReactorClientHttpConnector(httpClient))
                .codecs(configurer -> configurer
                        .defaultCodecs()
                        .maxInMemorySize(4 * 1024 * 1024))
                .defaultHeader(HttpHeaders.ACCEPT, "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .defaultHeader(HttpHeaders.ACCEPT_LANGUAGE, "en-IN,en;q=0.9")
                .defaultHeader(HttpHeaders.USER_AGENT, BROWSER_USER_AGENT)
                .build();
        this.objectMapper = objectMapper;
        this.enabled = enabled;
    }

    public List<ProviderSearchResult> enrichResults(List<ProviderSearchResult> results) {
        if (!enabled || results == null || results.isEmpty()) {
            return results;
        }

        AtomicInteger remainingBudget = new AtomicInteger(MAX_URLS_PER_SEARCH);
        List<ProviderSearchResult> passOneResults = new ArrayList<>(results.size());

        // Pass 1 across all providers: prioritize unpriced / unknown-stock offers first.
        for (ProviderSearchResult result : results) {
            if (result == null || !result.successful() || result.products() == null || result.products().isEmpty()) {
                passOneResults.add(result);
                continue;
            }
            List<ProviderProduct> updated = enrichBatch(result.products(), true, remainingBudget);
            passOneResults.add(withProducts(result, updated));
        }

        if (remainingBudget.get() <= 0) {
            return propagateSharedProductDetails(passOneResults);
        }

        // Pass 2 across all providers: fill missing specs, descriptions, images, and MRP.
        List<ProviderSearchResult> passTwoResults = new ArrayList<>(passOneResults.size());
        for (ProviderSearchResult result : passOneResults) {
            if (result == null || !result.successful() || result.products() == null || result.products().isEmpty()) {
                passTwoResults.add(result);
                continue;
            }
            List<ProviderProduct> updated = enrichBatch(result.products(), false, remainingBudget);
            passTwoResults.add(withProducts(result, updated));
        }

        return propagateSharedProductDetails(passTwoResults);
    }

    private ProviderSearchResult withProducts(ProviderSearchResult source, List<ProviderProduct> products) {
        return new ProviderSearchResult(
                source.providerName(),
                source.searchQuery(),
                products == null ? source.products() : products,
                source.retrievedAt(),
                source.successful(),
                source.errorMessage()
        );
    }

    private List<ProviderSearchResult> propagateSharedProductDetails(List<ProviderSearchResult> results) {
        Map<String, String> descByVariant = new LinkedHashMap<>();
        Map<String, Map<String, String>> specsByVariant = new LinkedHashMap<>();
        Map<String, String> imageByVariant = new LinkedHashMap<>();
        String fallbackSharedImage = null;

        for (ProviderSearchResult result : results) {
            if (result == null || result.products() == null) {
                continue;
            }

            for (ProviderProduct p : result.products()) {
                if (p == null) {
                    continue;
                }
                String variantKey = extractVariantSignature(p.productTitle());
                if (hasText(p.description())) {
                    String current = descByVariant.get(variantKey);
                    if (current == null || p.description().length() > current.length()) {
                        descByVariant.put(variantKey, p.description());
                    }
                }

                if (p.specifications() != null && !p.specifications().isEmpty()) {
                    Map<String, String> currentSpecs = specsByVariant.get(variantKey);
                    if (currentSpecs == null || p.specifications().size() > currentSpecs.size()) {
                        specsByVariant.put(variantKey, p.specifications());
                    }
                }

                if (hasText(p.imageUrl()) && ProviderUrlUtils.isUsableImageUrl(p.imageUrl())) {
                    boolean isVerifiedShoppingThumb = p.imageUrl().contains("gstatic.com");
                    if (isVerifiedShoppingThumb || !imageByVariant.containsKey(variantKey)) {
                        imageByVariant.put(variantKey, p.imageUrl());
                    }
                    if (isVerifiedShoppingThumb || fallbackSharedImage == null) {
                        fallbackSharedImage = p.imageUrl();
                    }
                }
            }
        }

        List<ProviderSearchResult> propagated = new ArrayList<>(results.size());
        for (ProviderSearchResult result : results) {
            if (result == null || result.products() == null) {
                propagated.add(result);
                continue;
            }

            List<ProviderProduct> updated = new ArrayList<>(result.products().size());
            for (ProviderProduct p : result.products()) {
                if (p == null) {
                    continue;
                }

                String variantKey = extractVariantSignature(p.productTitle());
                String sharedDesc = descByVariant.get(variantKey);
                Map<String, String> sharedSpecs = specsByVariant.getOrDefault(variantKey, Map.of());
                String sharedImage = imageByVariant.getOrDefault(variantKey, fallbackSharedImage);

                String resolvedDesc = hasText(p.description()) ? p.description() : sharedDesc;
                String resolvedImage = hasText(p.imageUrl()) ? p.imageUrl() : sharedImage;
                Map<String, String> resolvedSpecs = new LinkedHashMap<>();
                if (p.specifications() != null && !p.specifications().isEmpty()) {
                    resolvedSpecs.putAll(p.specifications());
                } else if (!sharedSpecs.isEmpty()) {
                    resolvedSpecs.putAll(sharedSpecs);
                }
                enrichTechnicalSpecsFromText(p.productTitle(), resolvedDesc, resolvedSpecs);

                boolean descChanged = !java.util.Objects.equals(resolvedDesc, p.description());
                boolean imageChanged = !java.util.Objects.equals(resolvedImage, p.imageUrl());
                boolean specsChanged = !resolvedSpecs.equals(p.specifications() == null ? Map.of() : p.specifications());

                if (!descChanged && !imageChanged && !specsChanged) {
                    updated.add(p);
                } else {
                    updated.add(new ProviderProduct(
                            p.productTitle(),
                            p.merchantName(),
                            p.merchantDomain(),
                            p.providerProductId(),
                            p.price(),
                            p.originalPrice(),
                            p.currency(),
                            p.productUrl(),
                            resolvedImage,
                            p.deliveryInformation(),
                            p.providerName(),
                            p.availability(),
                            resolvedDesc,
                            p.stockNote(),
                            resolvedSpecs.isEmpty() ? Map.of() : Map.copyOf(resolvedSpecs)
                    ));
                }
            }

            propagated.add(new ProviderSearchResult(
                    result.providerName(),
                    result.searchQuery(),
                    updated,
                    result.retrievedAt(),
                    result.successful(),
                    result.errorMessage()
            ));
        }
        return propagated;
    }

    private String extractVariantSignature(String title) {
        if (!hasText(title)) {
            return "default";
        }
        String lower = title.toLowerCase(Locale.ROOT);
        List<String> parts = new ArrayList<>();

        Matcher memMatcher = Pattern.compile("\\b(\\d{1,4})\\s*(gb|tb)\\b").matcher(lower);
        while (memMatcher.find()) {
            parts.add(memMatcher.group(1) + memMatcher.group(2));
        }
        Matcher capMatcher = Pattern.compile("\\b(\\d+(?:\\.\\d+)?)\\s*(ml|l|litre|liter)\\b").matcher(lower);
        if (capMatcher.find()) {
            parts.add(capMatcher.group(1) + capMatcher.group(2));
        }
        Matcher cpuMatcher = Pattern.compile("\\b(i[3579]|ryzen\\s+[3579]|m[1-5])\\b").matcher(lower);
        if (cpuMatcher.find()) {
            parts.add(cpuMatcher.group(1).replaceAll("\\s+", ""));
        }
        for (String mod : List.of("pro", "max", "plus", "ultra", "lite", "mini")) {
            if (lower.matches(".*\\b" + mod + "\\b.*")) {
                parts.add(mod);
            }
        }
        return parts.isEmpty() ? "default" : String.join("|", parts);
    }

    private void enrichTechnicalSpecsFromText(String title, String description, Map<String, String> specs) {
        if (specs.size() >= MAX_SPEC_COUNT) {
            return;
        }
        String combined = (hasText(title) ? title : "") + " " + (hasText(description) ? description : "");
        if (combined.isBlank()) {
            return;
        }
        String lower = combined.toLowerCase(Locale.ROOT);

        if (!hasSpecKey(specs, "processor", "cpu", "chipset")) {
            Matcher cpu = Pattern.compile("\\b((?:intel\\s+core\\s+)?i[3579](?:-\\d{4,5}[a-z]{0,2})?|amd\\s+ryzen\\s+[3579](?:\\s+\\d{4}[a-z]*)?|ryzen\\s+[3579]|apple\\s+m[1-5](?:\\s+(?:pro|max|ultra))?|snapdragon\\s+\\d+[a-z]?|dimensity\\s+\\d+|helio\\s+[a-z]?\\d+)\\b", Pattern.CASE_INSENSITIVE).matcher(combined);
            if (cpu.find()) {
                specs.putIfAbsent("Processor", cleanText(cpu.group(1), 60));
            }
        }
        if (!hasSpecKey(specs, "ram", "memory")) {
            Matcher ram = Pattern.compile("\\b(\\d{1,3}\\s*GB)\\s*(?:DDR\\d[A-Z]*\\s*)?RAM\\b", Pattern.CASE_INSENSITIVE).matcher(combined);
            if (ram.find()) {
                specs.putIfAbsent("RAM", ram.group(1).toUpperCase(Locale.ROOT).replaceAll("\\s+", " "));
            }
        }
        if (!hasSpecKey(specs, "storage", "rom", "ssd", "hard drive", "internal")) {
            Matcher storage = Pattern.compile("\\b(\\d{1,4}\\s*(?:GB|TB))\\s*(?:NVMe\\s*|PCIe\\s*)?(?:SSD|HDD|ROM|Storage|Internal)\\b", Pattern.CASE_INSENSITIVE).matcher(combined);
            if (storage.find()) {
                specs.putIfAbsent("Storage", storage.group(1).toUpperCase(Locale.ROOT).replaceAll("\\s+", " "));
            }
        }
        if (!hasSpecKey(specs, "dimensions", "dimension", "size")) {
            Matcher dim = Pattern.compile("\\b(\\d+(?:\\.\\d+)?\\s*[x×]\\s*\\d+(?:\\.\\d+)?(?:\\s*[x×]\\s*\\d+(?:\\.\\d+)?)?\\s*(?:cm|mm|in|inches)?)\\b", Pattern.CASE_INSENSITIVE).matcher(combined);
            if (dim.find()) {
                specs.putIfAbsent("Dimensions", cleanText(dim.group(1), 40));
            }
        }
        if (!hasSpecKey(specs, "display", "screen size")) {
            Matcher display = Pattern.compile("\\b(\\d{1,2}(?:\\.\\d+)?\\s*(?:inch|inches|\"))\\b", Pattern.CASE_INSENSITIVE).matcher(combined);
            if (display.find()) {
                specs.putIfAbsent("Display Size", cleanText(display.group(1), 24));
            }
        }
        if (!hasSpecKey(specs, "battery", "battery capacity")) {
            Matcher bat = Pattern.compile("\\b(\\d{3,5}\\s*mAh)\\b", Pattern.CASE_INSENSITIVE).matcher(lower);
            if (bat.find()) {
                specs.putIfAbsent("Battery", bat.group(1).replace("mah", "mAh").replaceAll("\\s+", ""));
            }
        }
        if (!hasSpecKey(specs, "capacity", "volume")) {
            Matcher cap = Pattern.compile("\\b(\\d+(?:\\.\\d+)?\\s*(?:ml|litres?|liters?|l))\\b", Pattern.CASE_INSENSITIVE).matcher(combined);
            if (cap.find()) {
                specs.putIfAbsent("Capacity", cleanText(cap.group(1), 24));
            }
        }
    }

    private boolean hasSpecKey(Map<String, String> specs, String... keywords) {
        for (String existing : specs.keySet()) {
            String lower = existing.toLowerCase(Locale.ROOT);
            for (String keyword : keywords) {
                if (lower.contains(keyword)) {
                    return true;
                }
            }
        }
        return false;
    }

    private List<ProviderProduct> enrichBatch(
            List<ProviderProduct> products,
            boolean priorityPriceOrStockOnly,
            AtomicInteger remainingBudget
    ) {
        if (remainingBudget.get() <= 0) {
            return products;
        }

        List<ProviderProduct> enriched = Flux.fromIterable(products)
                .flatMapSequential(
                        product -> {
                            boolean matchesPass = priorityPriceOrStockOnly == needsPriceOrStock(product);
                            return matchesPass
                                    ? enrichIfEligible(product, remainingBudget)
                                    : Mono.justOrEmpty(product);
                        },
                        20
                )
                .collectList()
                .onErrorReturn(products)
                .block();

        return enriched == null ? products : enriched;
    }

    private boolean needsPriceOrStock(ProviderProduct product) {
        return product != null && (product.price() == null || product.availability() == OfferAvailability.UNKNOWN || isSuspiciousDeliveryOrFeePrice(product.price(), product.originalPrice(), product.originalPrice()));
    }

    public record ScrapedOfferSnapshot(
            BigDecimal price,
            BigDecimal mrp,
            OfferAvailability availability,
            String stockNote
    ) {}

    public Mono<ScrapedOfferSnapshot> inspectDirectPage(String productUrl) {
        if (!enabled || !isDirectRetailerUrl(productUrl)) {
            return Mono.empty();
        }
        return fetchPageHtml(productUrl)
                .map(this::extractOfferSnapshot)
                .onErrorResume(error -> {
                    log.debug("Direct-page stock inspection failed for {}: {}", productUrl, error.getMessage());
                    return Mono.empty();
                });
    }

    private Mono<ProviderProduct> enrichIfEligible(ProviderProduct product, AtomicInteger remainingBudget) {
        if (product == null || !needsEnrichment(product) || !isDirectRetailerUrl(product.productUrl()) || remainingBudget.getAndDecrement() <= 0) {
            return Mono.justOrEmpty(product);
        }

        return fetchPageHtml(product.productUrl())
                .map(html -> extractMetadata(product, html))
                .onErrorResume(error -> {
                    log.debug("Skipping direct-page enrichment for {}: {}",
                            product.productUrl(), error.getMessage());
                    return Mono.just(product);
                })
                .defaultIfEmpty(product);
    }

    private Mono<String> fetchPageHtml(String url) {
        return Mono.defer(() -> webClient.get()
                        .uri(URI.create(url.trim()))
                        .exchangeToMono(response -> {
                            if (!response.statusCode().is2xxSuccessful()) {
                                return Mono.empty();
                            }
                            return response.bodyToMono(String.class);
                        }))
                .timeout(REQUEST_TIMEOUT);
    }

    ScrapedOfferSnapshot extractOfferSnapshot(String html) {
        if (html == null || html.isBlank()) {
            return new ScrapedOfferSnapshot(null, null, OfferAvailability.UNKNOWN, null);
        }
        ScrapedPageData scraped = scrapeJsonLd(html);
        BigDecimal price = scraped.price != null ? scraped.price : extractMetaPrice(html);
        if (price == null) {
            price = extractMicrodataPrice(html);
        }
        String extractedVisibleText = stripTagsAndScripts(html);
        String stockNote = extractStockNoteFromText(extractedVisibleText);
        OfferAvailability availability = resolveAvailabilityFromPage(scraped, html, extractedVisibleText, stockNote, OfferAvailability.UNKNOWN);

        if (price == null) {
            price = extractFallbackHtmlPrice(extractedVisibleText, html);
        }

        return new ScrapedOfferSnapshot(price, scraped.mrp, availability, stockNote);
    }

    private BigDecimal resolveStructuredPrice(ScrapedPageData scraped, String html) {
        BigDecimal price = scraped.price != null ? scraped.price : extractMetaPrice(html);
        if (price == null) {
            price = extractMicrodataPrice(html);
        }
        return price;
    }

    private boolean isSuspiciousDeliveryOrFeePrice(
            BigDecimal candidatePrice,
            BigDecimal referencePrice,
            BigDecimal mrpPrice
    ) {
        if (candidatePrice == null) {
            return false;
        }
        BigDecimal baseline = referencePrice != null ? referencePrice : mrpPrice;
        if (baseline == null || baseline.compareTo(new BigDecimal("400")) < 0) {
            return false;
        }
        return candidatePrice.compareTo(baseline.multiply(new BigDecimal("0.15"))) < 0;
    }

    private boolean needsEnrichment(ProviderProduct product) {
        return product.price() == null
                || isSuspiciousDeliveryOrFeePrice(product.price(), product.originalPrice(), product.originalPrice())
                || product.availability() == OfferAvailability.UNKNOWN
                || !hasText(product.description())
                || !hasText(product.imageUrl())
                || !hasText(product.deliveryInformation())
                || product.originalPrice() == null
                || product.specifications() == null
                || product.specifications().isEmpty();
    }

    ProviderProduct extractMetadata(ProviderProduct product, String html) {
        if (html == null || html.isBlank()) {
            return product;
        }

        ScrapedPageData scraped = scrapeJsonLd(html);
        extractHtmlSpecifications(html, scraped.specifications);

        String visibleText = stripTagsAndScripts(html);
        BigDecimal structuredPagePrice = resolveStructuredPrice(scraped, html);

        BigDecimal price = product.price();
        if (price == null) {
            price = structuredPagePrice != null
                    ? structuredPagePrice
                    : extractFallbackHtmlPrice(visibleText, html);
        } else if (structuredPagePrice != null && isSuspiciousDeliveryOrFeePrice(price, structuredPagePrice, scraped.mrp)) {
            price = structuredPagePrice;
        } else if (product.originalPrice() != null
                && isSuspiciousDeliveryOrFeePrice(price, product.originalPrice(), product.originalPrice())) {
            BigDecimal fallback = extractFallbackHtmlPrice(visibleText, html);
            if (fallback != null && !isSuspiciousDeliveryOrFeePrice(fallback, product.originalPrice(), product.originalPrice())) {
                price = fallback;
            }
        }

        String stockNote = hasText(product.stockNote())
                ? product.stockNote()
                : extractStockNoteFromText(visibleText);
        if (!hasText(stockNote) && hasText(product.description())) {
            stockNote = extractStockNoteFromText(product.description());
        }

        OfferAvailability availability = resolveAvailabilityFromPage(scraped, html, visibleText, stockNote, product.availability());

        String imageUrl = normalizeImageUrl(product.imageUrl(), product.productUrl());
        if (!hasText(imageUrl)) {
            imageUrl = normalizeImageUrl(scraped.imageUrl, product.productUrl());
        }
        if (!hasText(imageUrl)) {
            imageUrl = extractOgImage(html, product.productUrl());
        }

        String description = hasText(product.description())
                ? product.description()
                : (hasText(scraped.description) ? scraped.description : extractMetaDescription(html));

        BigDecimal originalPrice = product.originalPrice() != null
                ? product.originalPrice()
                : scraped.mrp;

        String deliveryInfo = resolveDeliveryInformation(scraped, visibleText, product.deliveryInformation());

        Map<String, String> mergedSpecs = new LinkedHashMap<>();
        if (product.specifications() != null) {
            mergedSpecs.putAll(product.specifications());
        }
        scraped.specifications.forEach(mergedSpecs::putIfAbsent);
        enrichTechnicalSpecsFromText(product.productTitle(), description, mergedSpecs);

        return new ProviderProduct(
                product.productTitle(),
                product.merchantName(),
                product.merchantDomain(),
                product.providerProductId(),
                price,
                originalPrice,
                product.currency(),
                product.productUrl(),
                imageUrl,
                deliveryInfo,
                product.providerName(),
                availability,
                cleanText(description, MAX_DESCRIPTION_LENGTH),
                stockNote,
                mergedSpecs.isEmpty() ? Map.of() : Map.copyOf(mergedSpecs)
        );
    }

    private static final class ScrapedPageData {
        BigDecimal price;
        OfferAvailability availability = OfferAvailability.UNKNOWN;
        String imageUrl;
        String description;
        String deliveryInfo;
        BigDecimal mrp;
        final Map<String, String> specifications = new LinkedHashMap<>();
    }

    private ScrapedPageData scrapeJsonLd(String html) {
        ScrapedPageData data = new ScrapedPageData();
        Matcher matcher = JSON_LD_PATTERN.matcher(html);
        while (matcher.find()) {
            String rawJson = matcher.group(1).trim();
            if (rawJson.isEmpty()) {
                continue;
            }
            try {
                JsonNode root = objectMapper.readTree(rawJson);
                collectFromJsonLdNode(root, data);
            } catch (Exception ignored) {
                // Ignore malformed JSON-LD blocks on third-party pages.
            }
        }
        return data;
    }

    private void collectFromJsonLdNode(JsonNode node, ScrapedPageData data) {
        if (node == null || node.isNull()) {
            return;
        }

        if (node.isArray()) {
            for (JsonNode element : node) {
                collectFromJsonLdNode(element, data);
            }
            return;
        }

        if (data.availability == OfferAvailability.UNKNOWN && node.has("availability")) {
            data.availability = parseAvailabilityValue(node.path("availability").asText(""));
        }

        if (!hasText(data.description) && node.has("description")) {
            String desc = cleanText(node.path("description").asText(""), MAX_DESCRIPTION_LENGTH);
            if (hasText(desc)) {
                data.description = desc;
            }
        }

        if (!hasText(data.imageUrl) && node.has("image")) {
            String img = extractImageFromNode(node.path("image"));
            if (hasText(img)) {
                data.imageUrl = img;
            }
        }

        if (data.mrp == null && node.has("highPrice")) {
            data.mrp = parsePositiveDecimal(node.path("highPrice"));
        }

        String currency = node.path("priceCurrency").asText("");
        boolean isInrOrUnspecified = currency.isBlank() || currency.equalsIgnoreCase("INR");
        if (data.price == null && isInrOrUnspecified) {
            if (node.has("price")) {
                data.price = parsePositiveDecimal(node.path("price"));
            } else if (node.has("lowPrice")) {
                data.price = parsePositiveDecimal(node.path("lowPrice"));
            }
        }

        if (data.mrp == null && node.has("priceSpecification")) {
            JsonNode spec = node.path("priceSpecification");
            if (spec.isArray() && !spec.isEmpty()) {
                spec = spec.get(0);
            }
            String priceType = spec.path("priceType").asText("");
            if (priceType.toLowerCase(Locale.ROOT).contains("listprice")
                    || priceType.toLowerCase(Locale.ROOT).contains("mrp")) {
                data.mrp = parsePositiveDecimal(spec.path("price"));
            }
        }

        addJsonLdSpec(node, "brand", "Brand", data.specifications);
        addJsonLdSpec(node, "model", "Model", data.specifications);
        addJsonLdSpec(node, "material", "Material", data.specifications);
        addJsonLdSpec(node, "color", "Colour", data.specifications);
        addJsonLdSpec(node, "manufacturer", "Manufacturer", data.specifications);
        addJsonLdSpec(node, "sku", "SKU", data.specifications);
        addJsonLdSpec(node, "mpn", "Part Number", data.specifications);

        if (node.has("additionalProperty") && node.path("additionalProperty").isArray()) {
            for (JsonNode prop : node.path("additionalProperty")) {
                addSpecEntry(data.specifications, prop.path("name").asText(""), prop.path("value").asText(""));
            }
        }

        if (node.has("offers")) {
            collectFromJsonLdNode(node.path("offers"), data);
        }

        if (!hasText(data.deliveryInfo) && node.has("shippingDetails")) {
            String shipping = extractJsonLdShippingInfo(node.path("shippingDetails"));
            if (hasText(shipping)) {
                data.deliveryInfo = shipping;
            }
        }

        if (node.has("@graph")) {
            collectFromJsonLdNode(node.path("@graph"), data);
        }
    }

    private String extractJsonLdShippingInfo(JsonNode shippingNode) {
        if (shippingNode == null || shippingNode.isNull()) {
            return null;
        }
        if (shippingNode.isArray() && !shippingNode.isEmpty()) {
            shippingNode = shippingNode.get(0);
        }
        List<String> parts = new ArrayList<>();
        JsonNode deliveryTime = shippingNode.path("deliveryTime");
        if (deliveryTime.isObject()) {
            JsonNode transit = deliveryTime.path("transitTime");
            if (transit.isObject()) {
                String min = transit.path("minValue").asText("");
                String max = transit.path("maxValue").asText("");
                String unit = transit.path("unitCode").asText("DAY");
                String unitLabel = unit.equalsIgnoreCase("DAY") || unit.equalsIgnoreCase("d") ? "days" : unit.toLowerCase(Locale.ROOT);
                if (!min.isBlank() && !max.isBlank()) {
                    parts.add("Expected delivery: " + min + "-" + max + " " + unitLabel);
                } else if (!max.isBlank()) {
                    parts.add("Expected delivery: up to " + max + " " + unitLabel);
                }
            }
        }
        JsonNode dest = shippingNode.path("shippingDestination");
        if (dest.isObject()) {
            String country = dest.path("addressCountry").asText("");
            String region = dest.path("addressRegion").asText("");
            if (!region.isBlank()) {
                parts.add("Delivers to " + region);
            } else if ("IN".equalsIgnoreCase(country)) {
                parts.add("Pan India delivery");
            }
        }
        return parts.isEmpty() ? null : cleanText(String.join(" · ", parts), 240);
    }

    private String resolveDeliveryInformation(
            ScrapedPageData scraped,
            String visibleText,
            String existingDeliveryInfo
    ) {
        List<String> parts = new ArrayList<>();
        if (hasText(existingDeliveryInfo)) {
            parts.add(cleanText(existingDeliveryInfo, 140));
        }
        if (hasText(scraped.deliveryInfo) && !containsIgnoreCase(parts, scraped.deliveryInfo)) {
            parts.add(scraped.deliveryInfo);
        }
        if (hasText(visibleText)) {
            Matcher expectedMatcher = EXPECTED_DELIVERY_PATTERN.matcher(visibleText);
            if (expectedMatcher.find()) {
                String match = cleanText(expectedMatcher.group(1), 90);
                if (hasText(match) && !containsIgnoreCase(parts, match)) {
                    parts.add(match);
                }
            }
            Matcher locationMatcher = DELIVERY_LOCATION_PATTERN.matcher(visibleText);
            if (locationMatcher.find()) {
                String locMatch = cleanText(locationMatcher.group(1), 80);
                if (hasText(locMatch) && !containsIgnoreCase(parts, locMatch)) {
                    parts.add(locMatch);
                }
            }
        }
        if (parts.isEmpty()) {
            return null;
        }
        return cleanText(String.join(" · ", parts), 255);
    }

    private boolean containsIgnoreCase(List<String> existing, String candidate) {
        String lower = candidate.toLowerCase(Locale.ROOT);
        for (String item : existing) {
            if (item != null && item.toLowerCase(Locale.ROOT).contains(lower)) {
                return true;
            }
        }
        return false;
    }

    private void addJsonLdSpec(
            JsonNode node,
            String field,
            String label,
            Map<String, String> specs
    ) {
        if (!node.has(field)) {
            return;
        }
        JsonNode val = node.path(field);
        String text = val.isObject() ? val.path("name").asText("") : val.asText("");
        addSpecEntry(specs, label, text);
    }

    private void extractHtmlSpecifications(String html, Map<String, String> specs) {
        if (specs.size() >= MAX_SPEC_COUNT) {
            return;
        }
        Matcher tableMatcher = TABLE_ROW_PAIR_PATTERN.matcher(html);
        while (tableMatcher.find() && specs.size() < MAX_SPEC_COUNT) {
            addSpecEntry(specs, tableMatcher.group(1), tableMatcher.group(2));
        }
        Matcher dlMatcher = DL_PAIR_PATTERN.matcher(html);
        while (dlMatcher.find() && specs.size() < MAX_SPEC_COUNT) {
            addSpecEntry(specs, dlMatcher.group(1), dlMatcher.group(2));
        }
        Matcher liMatcher = LI_COLON_PAIR_PATTERN.matcher(html);
        while (liMatcher.find() && specs.size() < MAX_SPEC_COUNT) {
            addSpecEntry(specs, liMatcher.group(1), liMatcher.group(2));
        }
    }

    private void addSpecEntry(Map<String, String> specs, String rawKey, String rawValue) {
        if (specs.size() >= MAX_SPEC_COUNT) {
            return;
        }
        String key = cleanText(rawKey, 45);
        String value = cleanText(rawValue, 120);
        if (!hasText(key) || !hasText(value)) {
            return;
        }
        if (key.length() < 2 || key.contains("{") || value.contains("{") || value.equalsIgnoreCase("null") || key.equalsIgnoreCase(value)) {
            return;
        }
        specs.putIfAbsent(key, value);
    }

    private String stripTagsAndScripts(String html) {
        String withoutScripts = SCRIPT_OR_STYLE_PATTERN.matcher(html).replaceAll(" ");
        String plain = HTML_TAG_PATTERN.matcher(withoutScripts).replaceAll(" ");
        return MULTI_SPACE.matcher(plain).replaceAll(" ").trim();
    }

    private String extractStockNoteFromText(String plainText) {
        if (!hasText(plainText)) {
            return null;
        }
        Matcher matcher = STOCK_COUNT_PATTERN.matcher(plainText);
        if (matcher.find()) {
            return SupplierProcurementUtils.sanitizeStockNote(cleanText(matcher.group(1), 100));
        }
        return null;
    }

    private OfferAvailability resolveAvailabilityFromPage(
            ScrapedPageData scraped,
            String html,
            String visibleText,
            String stockNote,
            OfferAvailability existingAvailability
    ) {
        OfferAvailability explicitPageOutOfStock = detectStrongOutOfStockInPage(visibleText);
        if (explicitPageOutOfStock == OfferAvailability.OUT_OF_STOCK) {
            return OfferAvailability.OUT_OF_STOCK;
        }

        OfferAvailability availability = existingAvailability != null && existingAvailability != OfferAvailability.UNKNOWN
                ? existingAvailability
                : (scraped.availability != OfferAvailability.UNKNOWN ? scraped.availability : extractMetaAvailability(html));

        if (availability == OfferAvailability.UNKNOWN) {
            availability = extractMicrodataAvailability(html);
        }

        if (availability == OfferAvailability.UNKNOWN) {
            availability = extractHtmlTextAvailability(visibleText);
        }

        if (availability == OfferAvailability.UNKNOWN
                && hasText(stockNote)
                && POSITIVE_STOCK_COUNT_PATTERN.matcher(stockNote).find()) {
            availability = OfferAvailability.IN_STOCK;
        }
        return availability;
    }

    private OfferAvailability detectStrongOutOfStockInPage(String visibleText) {
        if (!hasText(visibleText)) {
            return OfferAvailability.UNKNOWN;
        }
        String lower = visibleText.toLowerCase(Locale.ROOT);
        if (lower.contains("notify me when available")
                || lower.contains("notify me when back in stock")
                || lower.contains("currently unavailable")
                || lower.contains("temporarily out of stock")
                || lower.contains("this item is currently out of stock")) {
            return OfferAvailability.OUT_OF_STOCK;
        }
        boolean hasOutOfStock = lower.contains("out of stock") || lower.contains("sold out");
        boolean hasPurchaseCta = lower.contains("add to cart") || lower.contains("buy now");
        if (hasOutOfStock && !hasPurchaseCta) {
            return OfferAvailability.OUT_OF_STOCK;
        }
        return OfferAvailability.UNKNOWN;
    }

    private OfferAvailability extractHtmlTextAvailability(String visibleText) {
        if (!hasText(visibleText)) {
            return OfferAvailability.UNKNOWN;
        }
        String lower = visibleText.toLowerCase(Locale.ROOT);
        if (lower.contains("currently unavailable")
                || lower.contains("temporarily out of stock")
                || lower.contains("notify me when available")
                || lower.contains("out of stock")
                || lower.contains("sold out")) {
            return OfferAvailability.OUT_OF_STOCK;
        }
        if (lower.contains("in stock")
                || lower.contains("ready to ship")
                || POSITIVE_STOCK_COUNT_PATTERN.matcher(lower).find()) {
            return OfferAvailability.IN_STOCK;
        }
        return OfferAvailability.UNKNOWN;
    }

    private String extractImageFromNode(JsonNode imageNode) {
        if (imageNode == null || imageNode.isNull()) {
            return null;
        }
        if (imageNode.isTextual()) {
            return normalizeImageUrl(imageNode.asText(""), null);
        }
        if (imageNode.isArray() && !imageNode.isEmpty()) {
            return extractImageFromNode(imageNode.get(0));
        }
        if (imageNode.has("url")) {
            return extractImageFromNode(imageNode.path("url"));
        }
        if (imageNode.has("contentUrl")) {
            return extractImageFromNode(imageNode.path("contentUrl"));
        }
        return null;
    }

    private BigDecimal parsePositiveDecimal(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        try {
            BigDecimal value = node.isNumber()
                    ? node.decimalValue()
                    : new BigDecimal(node.asText("").replaceAll("[^0-9.]", ""));
            return value.compareTo(BigDecimal.ZERO) > 0 ? value : null;
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    private OfferAvailability extractMetaAvailability(String html) {
        Matcher matcher = META_AVAILABILITY_PATTERN.matcher(html);
        if (matcher.find()) {
            return parseAvailabilityValue(matcher.group(1));
        }
        return OfferAvailability.UNKNOWN;
    }

    private OfferAvailability extractMicrodataAvailability(String html) {
        Matcher matcher = MICRODATA_AVAILABILITY_PATTERN.matcher(html);
        if (matcher.find()) {
            return parseAvailabilityValue(matcher.group(1));
        }
        return OfferAvailability.UNKNOWN;
    }

    private String extractOgImage(String html, String pageUrl) {
        Matcher matcher = OG_IMAGE_PATTERN.matcher(html);
        if (matcher.find()) {
            String raw = hasText(matcher.group(1)) ? matcher.group(1) : matcher.group(2);
            String resolved = normalizeImageUrl(raw, pageUrl);
            if (resolved != null) {
                return resolved;
            }
        }
        Matcher linkMatcher = LINK_IMAGE_SRC_PATTERN.matcher(html);
        if (linkMatcher.find()) {
            String resolved = normalizeImageUrl(linkMatcher.group(1), pageUrl);
            if (resolved != null) {
                return resolved;
            }
        }
        
        Matcher imgMatcher = IMG_ATTR_IMAGE_PATTERN.matcher(html);
        while (imgMatcher.find()) {
            String candidate = imgMatcher.group(1);
            String lower = candidate == null ? "" : candidate.toLowerCase(Locale.ROOT);
            if (lower.contains("sprite") || lower.contains("logo") || lower.contains("icon") || lower.startsWith("data:")) {
                continue;
            }
            String resolved = normalizeImageUrl(candidate, pageUrl);
            if (resolved != null) {
                return resolved;
            }
        }
        return null;
    }

    private String normalizeImageUrl(String rawUrl, String pageUrl) {
        if (!hasText(rawUrl)) {
            return null;
        }
        String trimmed = rawUrl.trim();
        if (trimmed.startsWith("data:") || trimmed.length() < 8) {
            return null;
        }
        String candidate = null;
        if (trimmed.startsWith("//")) {
            candidate = "https:" + trimmed;
        } else if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            candidate = trimmed;
        } else if (trimmed.startsWith("/") && hasText(pageUrl)) {
            try {
                URI base = URI.create(pageUrl.trim());
                if (base.getScheme() != null && base.getHost() != null) {
                    candidate = base.getScheme() + "://" + base.getHost() + trimmed;
                }
            } catch (IllegalArgumentException ignored) {
                return null;
            }
        }
        return ProviderUrlUtils.isUsableImageUrl(candidate) ? candidate : null;
    }

    private BigDecimal extractMetaPrice(String html) {
        Matcher currencyMatcher = META_CURRENCY_PATTERN.matcher(html);
        if (currencyMatcher.find()) {
            String curr = currencyMatcher.group(1).trim();
            if (!curr.isBlank() && !curr.equalsIgnoreCase("INR")) {
                return null;
            }
        }
        Matcher matcher = META_PRICE_PATTERN.matcher(html);
        if (matcher.find()) {
            return parseDecimalString(matcher.group(1));
        }
        return null;
    }

    private BigDecimal extractMicrodataPrice(String html) {
        Matcher matcher = MICRODATA_PRICE_PATTERN.matcher(html);
        if (matcher.find()) {
            return parseDecimalString(matcher.group(1));
        }
        return null;
    }

    private BigDecimal extractFallbackHtmlPrice(String visibleText, String html) {
        Matcher jsonMatcher = INLINE_JSON_PRICE_PATTERN.matcher(html);
        if (jsonMatcher.find()) {
            BigDecimal val = parseDecimalString(jsonMatcher.group(1));
            if (val != null) {
                return val;
            }
        }
        return ProviderUrlUtils.extractProductInrPrice(visibleText);
    }

    private BigDecimal parseDecimalString(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            BigDecimal value = new BigDecimal(raw.replaceAll("[^0-9.]", ""));
            return value.compareTo(BigDecimal.ZERO) > 0 ? value : null;
        } catch (NumberFormatException exception) {
            return null;
        }
    }

    private String extractMetaDescription(String html) {
        Matcher matcher = META_DESCRIPTION_PATTERN.matcher(html);
        if (matcher.find()) {
            return cleanText(matcher.group(1), MAX_DESCRIPTION_LENGTH);
        }
        return null;
    }

    private String cleanText(String raw, int maxLen) {
        if (!hasText(raw)) {
            return null;
        }
        String text = HTML_TAG_PATTERN.matcher(raw).replaceAll(" ");
        text = text.replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&nbsp;", " ");
        text = MULTI_SPACE.matcher(text).replaceAll(" ").trim();
        if (text.isEmpty()) {
            return null;
        }
        return text.length() <= maxLen
                ? text
                : text.substring(0, maxLen - 3).trim() + "...";
    }

    private OfferAvailability parseAvailabilityValue(String rawValue) {
        if (rawValue == null || rawValue.isBlank()) {
            return OfferAvailability.UNKNOWN;
        }

        String normalized = rawValue.trim().toLowerCase(Locale.ROOT);
        if (normalized.contains("outofstock")
                || normalized.contains("out of stock")
                || normalized.contains("soldout")
                || normalized.contains("discontinued")) {
            return OfferAvailability.OUT_OF_STOCK;
        }
        if (normalized.contains("instock")
                || normalized.contains("in stock")
                || normalized.contains("available")
                || normalized.contains("preorder")
                || normalized.contains("limitedavailability")) {
            return OfferAvailability.IN_STOCK;
        }

        return OfferAvailability.UNKNOWN;
    }

    private boolean isDirectRetailerUrl(String url) {
        return ProviderUrlUtils.isDirectVendorUrl(url);
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
