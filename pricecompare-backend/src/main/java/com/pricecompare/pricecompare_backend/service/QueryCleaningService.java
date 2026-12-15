package com.pricecompare.pricecompare_backend.service;

import org.springframework.stereotype.Service;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Cleans unclear, noisy, misspelled, or poorly spaced user product queries
 * before sending them to external shopping providers and relevance filtering.
 */
@Service
public class QueryCleaningService {

    private static final Pattern STRAY_PUNCTUATION = Pattern.compile("[!@#$%^*_=~`|<>\"';:?\\\\\\[\\]{}]+");
    private static final Pattern MULTI_SPACE = Pattern.compile("\\s+");
    private static final Pattern JOINED_PRO_MAX = Pattern.compile("(?i)\\bpro\\s*max\\b");
    private static final Pattern JOINED_PRO_PLUS = Pattern.compile("(?i)\\bpro\\s*plus\\b");
    private static final Pattern JOINED_UNIT_SPACE = Pattern.compile("(?i)\\b(\\d+(?:\\.\\d+)?)\\s+(gb|tb|mb|ml|kg|mah)\\b");
    private static final Pattern TYPO_INSPIRATION = Pattern.compile("(?i)\\binspiration\\b");
    private static final Pattern TYPO_SAMSUNG = Pattern.compile("(?i)\\bsamsng\\b");
    private static final Pattern TYPO_LENOVO = Pattern.compile("(?i)\\blenova\\b");
    private static final Pattern TYPO_XIAOMI = Pattern.compile("(?i)\\b(?:xiomi|xaomi|xiami)\\b");

    public String cleanForSearch(String rawQuery) {
        if (rawQuery == null) {
            return "";
        }

        String normalized = Normalizer.normalize(rawQuery, Normalizer.Form.NFKC);
        String cleaned = STRAY_PUNCTUATION.matcher(normalized).replaceAll(" ");
        cleaned = JOINED_PRO_MAX.matcher(cleaned).replaceAll("Pro Max");
        cleaned = JOINED_PRO_PLUS.matcher(cleaned).replaceAll("Pro Plus");
        cleaned = JOINED_UNIT_SPACE.matcher(cleaned).replaceAll("$1$2");

        String lower = cleaned.toLowerCase(Locale.ROOT);
        if (lower.contains("dell") || lower.contains("laptop")) {
            cleaned = TYPO_INSPIRATION.matcher(cleaned).replaceAll("Inspiron");
        }
        cleaned = TYPO_SAMSUNG.matcher(cleaned).replaceAll("Samsung");
        cleaned = TYPO_LENOVO.matcher(cleaned).replaceAll("Lenovo");
        cleaned = TYPO_XIAOMI.matcher(cleaned).replaceAll("Xiaomi");

        cleaned = MULTI_SPACE.matcher(cleaned).replaceAll(" ").trim();

        if (cleaned.isEmpty()) {
            return rawQuery.trim();
        }

        if (cleaned.equalsIgnoreCase("iphone")) {
            return "iPhone";
        }

        return cleaned;
    }
}
