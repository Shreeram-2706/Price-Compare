package com.pricecompare.pricecompare_backend.service;

import com.pricecompare.pricecompare_backend.integration.provider.ProviderUrlUtils;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Classifies B2B/wholesale supplier listings and extracts Minimum Order Quantity (MOQ)
 * hints from vendor metadata, titles, and scraped HTML notes.
 */
public final class SupplierProcurementUtils {

    private static final Set<String> SUPPLIER_KEYWORDS = Set.of(
            "indiamart", "tradeindia", "exportersindia", "moglix",
            "industrybuying", "l&t-sufin", "lntsufin", "tolexo",
            "supplyvan", "udaan", "shakedeal", "power2sme",
            "gem portal", "gem.gov.in", "amazon business",
            "flipkart wholesale", "justdial"
    );

    private static final Set<String> SUPPLIER_DOMAIN_SUFFIXES = Set.of(
            "indiamart.com", "tradeindia.com", "exportersindia.com",
            "moglix.com", "industrybuying.com", "lntsufin.com",
            "tolexo.com", "supplyvan.com", "udaan.com",
            "shakedeal.com", "power2sme.com", "gem.gov.in"
    );

    private static final Set<String> RETAIL_ONLY_PLATFORMS = Set.of(
            "amazon india", "flipkart", "meesho", "snapdeal", "tata cliq",
            "jiomart", "croma", "reliance digital", "vijay sales",
            "myntra", "nykaa", "apple india", "swiggy instamart",
            "blinkit", "zepto", "poorvika", "sangeetha mobiles", "pai international"
    );

    private static final List<String> BULK_TEXT_SIGNALS = List.of(
            "wholesale", "wholesaler", "bulk order", "bulk price",
            "manufacturer", "distributor", "supplier",
            "minimum order", "min order", "min. order",
            "/ piece", "/piece", "/ unit", "/unit", "/ box", "/pack"
    );

    private static final Pattern STRICT_MOQ_WORD_PATTERN = Pattern.compile(
            "\\bmoq\\b\\s*[:=\\-]",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern GARBAGE_STOCK_NOTE_PATTERN = Pattern.compile(
            "^(?:mOQ\\d+|.*\\b[a-z]{1,2}[A-Z]{2,}\\d+\\b.*)$"
    );

    private static final List<Pattern> MOQ_PATTERNS = List.of(
            Pattern.compile("\\b(?:moq|min\\.?\\s*order(?:\\s*(?:qty|quantity))?)(?:\\s*[:=\\-]\\s*|\\s+)([1-9]\\d{0,4})\\b", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\bminimum\\s+([1-9]\\d{0,4})\\s+(?:pcs?|pieces?|units?|sets?|boxes?|cartons?|packs?|nos?)\\b", Pattern.CASE_INSENSITIVE),
            Pattern.compile("\\b([1-9]\\d{0,4})\\s+(?:pcs?|pieces?|units?|sets?|boxes?|cartons?)\\s+min(?:\\.|imum)?\\b", Pattern.CASE_INSENSITIVE)
    );

    private SupplierProcurementUtils() {
    }

    public static boolean isWholesaleSupplier(
            String merchantName,
            String productUrl,
            String title,
            String description,
            String stockNote
    ) {
        String nameLower = safeLower(merchantName);
        for (String keyword : SUPPLIER_KEYWORDS) {
            if (nameLower.contains(keyword)) {
                return true;
            }
        }

        String host = ProviderUrlUtils.extractHostDomain(productUrl);
        if (host != null) {
            for (String domain : SUPPLIER_DOMAIN_SUFFIXES) {
                if (host.equals(domain) || host.endsWith("." + domain)) {
                    return true;
                }
            }
        }

        if (RETAIL_ONLY_PLATFORMS.contains(nameLower)) {
            return false;
        }

        String cleanNote = sanitizeStockNote(stockNote);
        String combined = safeLower(title) + " " + safeLower(description) + " " + safeLower(cleanNote);
        for (String signal : BULK_TEXT_SIGNALS) {
            if (combined.contains(signal)) {
                return true;
            }
        }
        return STRICT_MOQ_WORD_PATTERN.matcher(combined).find();
    }

    public static String sanitizeStockNote(String rawNote) {
        if (rawNote == null || rawNote.isBlank()) {
            return null;
        }
        String trimmed = rawNote.trim();
        if (GARBAGE_STOCK_NOTE_PATTERN.matcher(trimmed).matches()) {
            return null;
        }
        if (trimmed.matches("(?i)^[a-z]+\\s*\\d+$")) {
            return null;
        }
        return trimmed;
    }

    public static Integer extractMinimumOrderQty(
            String stockNote,
            String title,
            String description
    ) {
        for (String candidate : List.of(safe(sanitizeStockNote(stockNote)), safe(title), safe(description))) {
            if (candidate.isEmpty()) {
                continue;
            }
            for (Pattern pattern : MOQ_PATTERNS) {
                Matcher matcher = pattern.matcher(candidate);
                if (matcher.find()) {
                    try {
                        int moq = Integer.parseInt(matcher.group(1));
                        if (moq >= 2 && moq <= 100_000) {
                            return moq;
                        }
                    } catch (NumberFormatException ignored) {
                        // Ignore invalid integer capture
                    }
                }
            }
        }
        return null;
    }

    private static String safe(String value) {
        return value == null ? "" : value.trim();
    }

    private static String safeLower(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }
}
