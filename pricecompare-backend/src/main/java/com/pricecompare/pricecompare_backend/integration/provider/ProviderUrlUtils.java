package com.pricecompare.pricecompare_backend.integration.provider;

import java.math.BigDecimal;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Normalizes merchant URLs and ensures Google Shopping redirect/wrapper URLs
 * are unwrapped or rejected so users always navigate to direct vendor websites.
 */
public final class ProviderUrlUtils {

    private static final Pattern INR_PRICE_PATTERN = Pattern.compile(
            "(?:₹|INR|Rs\\.?)\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)",
            Pattern.CASE_INSENSITIVE
    );

    private static final List<String> NON_PRODUCT_PRICE_CONTEXT = List.of(
            "delivery", "shipping", "freight", "charge", "charges",
            "fee", "emi", "/mo", "per month", "cashback", "save ",
            "discount", "coupon", "voucher", "cod ", "orders above",
            "orders under", "starting from"
    );

    private ProviderUrlUtils() {
    }

    /**
     * Extracts the first valid INR product price from text, ignoring amounts preceded by
     * shipping/delivery/EMI/cashback/discount context (e.g. "Delivery. From ₹50").
     */
    public static BigDecimal extractProductInrPrice(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        Matcher matcher = INR_PRICE_PATTERN.matcher(text);
        while (matcher.find()) {
            int start = Math.max(0, matcher.start() - 40);
            String prefixLower = text.substring(start, matcher.start()).toLowerCase(Locale.ROOT);
            if (isNonProductPriceContext(prefixLower)) {
                continue;
            }
            try {
                BigDecimal value = new BigDecimal(matcher.group(1).replace(",", ""));
                if (value.compareTo(BigDecimal.ZERO) > 0) {
                    return value;
                }
            } catch (NumberFormatException ignored) {
                // Skip invalid number format
            }
        }
        return null;
    }

    private static boolean isNonProductPriceContext(String prefixLower) {
        for (String token : NON_PRODUCT_PRICE_CONTEXT) {
            if (prefixLower.contains(token)) {
                return true;
            }
        }
        return prefixLower.matches(".*\\bfrom\\s*$");
    }

    public static boolean isDirectVendorUrl(String url) {
        return resolveDirectVendorUrl(url) != null;
    }

    public static String resolveDirectVendorUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.isBlank()) {
            return null;
        }

        String candidate = rawUrl.trim();
        URI uri = parseHttpUri(candidate);
        if (uri == null || uri.getHost() == null) {
            return null;
        }

        if (isGoogleHost(uri.getHost())) {
            String unwrapped = unwrapGoogleRedirect(uri);
            if (unwrapped == null) {
                return null;
            }
            URI unwrappedUri = parseHttpUri(unwrapped);
            if (unwrappedUri == null || unwrappedUri.getHost() == null || isGoogleHost(unwrappedUri.getHost())) {
                return null;
            }
            return unwrapped;
        }

        return candidate;
    }

    public static String extractHostDomain(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        String resolved = resolveDirectVendorUrl(url);
        URI uri = parseHttpUri(resolved != null ? resolved : url.trim());
        if (uri == null || uri.getHost() == null) {
            return null;
        }
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        return host.startsWith("www.") ? host.substring(4) : host;
    }

    public static boolean isUsableImageUrl(String url) {
        if (url == null || url.isBlank()) {
            return false;
        }
        String lower = url.trim().toLowerCase(Locale.ROOT);
        if ((!lower.startsWith("http://") && !lower.startsWith("https://")) || lower.length() < 12) {
            return false;
        }
        return !lower.endsWith(".gif")
                && !lower.contains(".gif?")
                && !lower.contains("transparent-pixel")
                && !lower.contains("grey-pixel")
                && !lower.contains("pixel.")
                && !lower.contains("spacer")
                && !lower.contains("1x1")
                && !lower.contains("blank.")
                && !lower.contains("placeholder")
                && !lower.contains("no-image")
                && !lower.contains("noimage")
                && !lower.contains("spinner")
                && !lower.contains("sprite")
                && !lower.contains("favicon");
    }

    public static boolean isGoogleHost(String host) {
        if (host == null || host.isBlank()) {
            return false;
        }
        String lower = host.toLowerCase(Locale.ROOT);
        return lower.equals("google.com")
                || lower.startsWith("google.")
                || lower.contains(".google.")
                || lower.equals("goo.gl")
                || lower.endsWith(".goo.gl")
                || lower.equals("g.page")
                || lower.endsWith(".g.page")
                || lower.endsWith("googleusercontent.com")
                || lower.endsWith("gstatic.com");
    }

    private static URI parseHttpUri(String value) {
        try {
            URI uri = URI.create(value);
            String scheme = uri.getScheme();
            if (scheme == null) {
                return null;
            }
            if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
                return null;
            }
            return uri;
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private static String unwrapGoogleRedirect(URI googleUri) {
        String query = googleUri.getRawQuery();
        if (query == null || query.isBlank()) {
            return null;
        }

        for (String param : query.split("&")) {
            int eq = param.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String key = param.substring(0, eq).toLowerCase(Locale.ROOT);
            if (!key.equals("q") && !key.equals("url") && !key.equals("adurl")) {
                continue;
            }
            String decoded = URLDecoder.decode(param.substring(eq + 1), StandardCharsets.UTF_8).trim();
            if (decoded.startsWith("http://") || decoded.startsWith("https://")) {
                return decoded;
            }
        }
        return null;
    }
}
