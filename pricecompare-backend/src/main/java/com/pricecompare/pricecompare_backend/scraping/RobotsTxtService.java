package com.pricecompare.pricecompare_backend.scraping;

import com.pricecompare.pricecompare_backend.config.VendorAdapterProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Fetches, caches, and evaluates site {@code /robots.txt} directives before scraping.
 */
@Component
public class RobotsTxtService {

    private static final Logger log = LoggerFactory.getLogger(RobotsTxtService.class);
    private static final int MAX_HOST_CACHE = 250;

    private record RobotsRules(
            List<String> disallowPaths,
            List<String> allowPaths,
            List<String> sitemapUrls,
            Instant expiresAt
    ) {}

    private final HttpPageFetcher pageFetcher;
    private final VendorAdapterProperties properties;
    private final Map<String, RobotsRules> rulesCache = Collections.synchronizedMap(
            new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, RobotsRules> eldest) {
                    return size() > MAX_HOST_CACHE;
                }
            }
    );

    public RobotsTxtService(HttpPageFetcher pageFetcher, VendorAdapterProperties properties) {
        this.pageFetcher = pageFetcher;
        this.properties = properties;
    }

    public Mono<Boolean> isAllowed(String url) {
        if (properties != null && !properties.isRobotsCheckEnabled()) {
            return Mono.just(true);
        }
        URI uri;
        try {
            uri = URI.create(url);
        } catch (Exception ex) {
            return Mono.just(false);
        }
        String scheme = uri.getScheme();
        String host = uri.getHost();
        if (scheme == null || host == null) {
            return Mono.just(false);
        }
        String path = (uri.getRawPath() == null || uri.getRawPath().isEmpty()) ? "/" : uri.getRawPath();
        String hostKey = scheme.toLowerCase(Locale.ROOT) + "://" + host.toLowerCase(Locale.ROOT);

        RobotsRules cached = rulesCache.get(hostKey);
        if (cached != null && Instant.now().isBefore(cached.expiresAt())) {
            return Mono.just(evaluateRules(cached, path));
        }

        String robotsUrl = hostKey + "/robots.txt";
        return pageFetcher.fetchPlainText(robotsUrl)
                .defaultIfEmpty("")
                .map(content -> {
                    RobotsRules parsed = parseRobotsTxt(content);
                    rulesCache.put(hostKey, parsed);
                    boolean allowed = evaluateRules(parsed, path);
                    if (!allowed) {
                        log.info("Robots.txt disallows path '{}' on {}", path, hostKey);
                    }
                    return allowed;
                });
    }

    public Mono<List<String>> getSitemapUrls(String siteUrl) {
        URI uri;
        try {
            uri = URI.create(siteUrl);
        } catch (Exception ex) {
            return Mono.just(List.of());
        }
        String scheme = uri.getScheme();
        String host = uri.getHost();
        if (scheme == null || host == null) {
            return Mono.just(List.of());
        }
        String hostKey = scheme.toLowerCase(Locale.ROOT) + "://" + host.toLowerCase(Locale.ROOT);
        RobotsRules cached = rulesCache.get(hostKey);
        if (cached != null && Instant.now().isBefore(cached.expiresAt())) {
            return Mono.just(cached.sitemapUrls().isEmpty() ? List.of(hostKey + "/sitemap.xml") : cached.sitemapUrls());
        }
        String robotsUrl = hostKey + "/robots.txt";
        return pageFetcher.fetchPlainText(robotsUrl)
                .defaultIfEmpty("")
                .map(content -> {
                    RobotsRules parsed = parseRobotsTxt(content);
                    rulesCache.put(hostKey, parsed);
                    return parsed.sitemapUrls().isEmpty() ? List.of(hostKey + "/sitemap.xml") : parsed.sitemapUrls();
                });
    }

    static RobotsRules parseRobotsTxt(String content) {
        List<String> disallow = new ArrayList<>();
        List<String> allow = new ArrayList<>();
        List<String> sitemaps = new ArrayList<>();
        if (content != null && !content.isBlank()) {
            boolean inWildcardSection = false;
            for (String rawLine : content.split("\\r?\\n")) {
                String line = rawLine.split("#", 2)[0].trim();
                if (line.isEmpty()) continue;
                String lower = line.toLowerCase(Locale.ROOT);
                if (lower.startsWith("sitemap:")) {
                    String sitemapUrl = line.substring("sitemap:".length()).trim();
                    if ((sitemapUrl.startsWith("http://") || sitemapUrl.startsWith("https://"))
                            && !sitemaps.contains(sitemapUrl)) {
                        sitemaps.add(sitemapUrl);
                    }
                } else if (lower.startsWith("user-agent:")) {
                    String agent = line.substring("user-agent:".length()).trim();
                    inWildcardSection = agent.equals("*") || agent.toLowerCase(Locale.ROOT).contains("pricecomparebot");
                } else if (inWildcardSection && lower.startsWith("disallow:")) {
                    String rule = line.substring("disallow:".length()).trim();
                    if (!rule.isEmpty()) {
                        disallow.add(rule);
                    }
                } else if (inWildcardSection && lower.startsWith("allow:")) {
                    String rule = line.substring("allow:".length()).trim();
                    if (!rule.isEmpty()) {
                        allow.add(rule);
                    }
                }
            }
        }
        return new RobotsRules(List.copyOf(disallow), List.copyOf(allow), List.copyOf(sitemaps), Instant.now().plusSeconds(3600));
    }

    static boolean evaluateRules(RobotsRules rules, String path) {
        if (rules == null || rules.disallowPaths().isEmpty()) {
            return true;
        }
        int longestDisallow = -1;
        for (String dis : rules.disallowPaths()) {
            if (pathMatchesRule(path, dis)) {
                longestDisallow = Math.max(longestDisallow, dis.length());
            }
        }
        if (longestDisallow < 0) {
            return true;
        }
        int longestAllow = -1;
        for (String alw : rules.allowPaths()) {
            if (pathMatchesRule(path, alw)) {
                longestAllow = Math.max(longestAllow, alw.length());
            }
        }
        return longestAllow >= longestDisallow;
    }

    private static boolean pathMatchesRule(String path, String rule) {
        if (rule.equals("/")) return true;
        if (rule.endsWith("*")) {
            return path.startsWith(rule.substring(0, rule.length() - 1));
        }
        return path.startsWith(rule);
    }
}
