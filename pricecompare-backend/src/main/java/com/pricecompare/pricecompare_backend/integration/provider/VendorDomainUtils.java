package com.pricecompare.pricecompare_backend.integration.provider;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Shared vendor domain classification, canonical Indian retailer naming,
 * and URL/currency normalization helpers used across shopping providers.
 */
public final class VendorDomainUtils {

    private static final Set<String> NON_VENDOR_DOMAINS = Set.of(
            "youtube.com", "youtu.be", "wikipedia.org", "facebook.com", "instagram.com",
            "twitter.com", "x.com", "linkedin.com", "reddit.com", "quora.com",
            "pinterest.com", "pinterest.in", "justdial.com", "sulekha.com",
            "indiatimes.com", "ndtv.com", "indianexpress.com", "hindustantimes.com",
            "gsmarena.com", "gadgets360.com", "91mobiles.com", "smartprix.com",
            "mysmartprice.com", "pricehistory.app", "pricebaba.com", "digit.in",
            "buyhatke.com", "buyhatke.in",
            "beebom.com", "techradar.com", "tomsguide.com", "trustedreviews.com",
            "olx.in", "quikr.com", "cashify.in"
    );

    private static final Map<String, String> DOMAIN_TO_RETAILER = Map.ofEntries(
            Map.entry("amazon.in", "Amazon India"),
            Map.entry("flipkart.com", "Flipkart"),
            Map.entry("meesho.com", "Meesho"),
            Map.entry("snapdeal.com", "Snapdeal"),
            Map.entry("shopclues.com", "ShopClues"),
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
            Map.entry("myntra.com", "Myntra"),
            Map.entry("ajio.com", "AJIO"),
            Map.entry("nykaa.com", "Nykaa"),
            Map.entry("nykaaman.com", "Nykaa Man"),
            Map.entry("purplle.com", "Purplle"),
            Map.entry("firstcry.com", "FirstCry"),
            Map.entry("bigbasket.com", "BigBasket"),
            Map.entry("swiggy.com", "Swiggy Instamart"),
            Map.entry("blinkit.com", "Blinkit"),
            Map.entry("zeptonow.com", "Zepto"),
            Map.entry("poorvika.com", "Poorvika"),
            Map.entry("sangeethamobiles.com", "Sangeetha Mobiles"),
            Map.entry("paiinternational.in", "Pai International"),
            Map.entry("bajajelectronics.com", "Bajaj Electronics"),
            Map.entry("lotmobiles.com", "Lot Mobiles"),
            Map.entry("bigcmobiles.com", "Big C Mobiles"),
            Map.entry("happimobiles.com", "Happi Mobiles"),
            Map.entry("apple.com", "Apple India"),
            Map.entry("samsung.com", "Samsung India"),
            Map.entry("mi.com", "Xiaomi India"),
            Map.entry("vivo.com", "Vivo India"),
            Map.entry("oneplus.in", "OnePlus India"),
            Map.entry("realme.com", "Realme India"),
            Map.entry("oppo.com", "OPPO India"),
            Map.entry("dell.com", "Dell India"),
            Map.entry("hp.com", "HP India"),
            Map.entry("lenovo.com", "Lenovo India"),
            Map.entry("asus.com", "ASUS India"),
            Map.entry("acer.com", "Acer India"),
            Map.entry("milton.in", "Milton India"),
            Map.entry("celloworld.com", "Cello World"),
            Map.entry("boat-lifestyle.com", "boAt"),
            Map.entry("gonoise.com", "Noise"),
            Map.entry("decathlon.in", "Decathlon India"),
            Map.entry("pepperfry.com", "Pepperfry"),
            Map.entry("urbanladder.com", "Urban Ladder"),
            Map.entry("ikea.com", "IKEA India"),
            Map.entry("lenskart.com", "Lenskart"),
            Map.entry("1mg.com", "Tata 1mg"),
            Map.entry("pharmeasy.in", "PharmEasy"),
            Map.entry("apollopharmacy.in", "Apollo Pharmacy"),
            Map.entry("netmeds.com", "Netmeds"),
            Map.entry("healthkart.com", "HealthKart"),
            Map.entry("headphonezone.in", "Headphone Zone"),
            Map.entry("mdcomputers.in", "MDComputers"),
            Map.entry("vedantcomputers.com", "Vedant Computers"),
            Map.entry("primeabgb.com", "PrimeABGB"),
            Map.entry("elitehubs.com", "EliteHubs"),
            Map.entry("computechstore.in", "Computech Store"),
            Map.entry("tanotis.com", "Tanotis"),
            Map.entry("toolsvilla.com", "Toolsvilla")
    );

    private static final Pattern TITLE_SUFFIX_PATTERN = Pattern.compile(
            "(?i)\\s*[-|:]\\s*(Amazon\\.in|Flipkart\\.com|Flipkart|Croma|Reliance Digital|Vijay Sales|JioMart|Tata CLiQ|Apple \\(IN\\)|IndiaMART|TradeIndia|ExportersIndia|Moglix|Industrybuying|Snapdeal|Meesho|Myntra|Nykaa|AJIO|BigBasket).*$"
    );

    private VendorDomainUtils() {
    }

    public static boolean isNonVendorDomain(String domain) {
        if (domain == null || domain.isBlank()) {
            return true;
        }
        String lower = domain.toLowerCase(Locale.ROOT);
        for (String blocked : NON_VENDOR_DOMAINS) {
            if (lower.equals(blocked) || lower.endsWith("." + blocked)) {
                return true;
            }
        }
        return false;
    }

    public static boolean isSearchOrCategoryUrl(String url) {
        if (url == null || url.isBlank()) {
            return true;
        }
        String lower = url.toLowerCase(Locale.ROOT);
        if (lower.contains("/s?")
                || lower.contains("/search?")
                || lower.contains("/search/")
                || lower.matches(".*[?&]q=.*")
                || lower.contains("/category/")
                || lower.contains("/categories/")
                || lower.contains("/collection/")
                || lower.contains("/collections/")
                || lower.contains("/catalog/")
                || lower.contains("/browse/")) {
            return true;
        }

        // B2B directory / category grids
        if (lower.contains("dir.indiamart.com/")
                || lower.contains("indiamart.com/impcat/")
                || lower.contains("indiamart.com/indianexporters/")
                || lower.contains("indiamart.com/city/")
                || lower.contains("tradeindia.com/manufacturers/")
                || lower.contains("tradeindia.com/suppliers/")
                || lower.contains("tradeindia.com/sellers/")
                || lower.contains("exportersindia.com/indian-manufacturers/")
                || lower.contains("exportersindia.com/indian-suppliers/")
                || lower.contains("exportersindia.com/industry/")) {
            return true;
        }

        // Quick-commerce & retail category listing pages (require individual product pages)
        if ((lower.contains("zepto.com/") || lower.contains("zeptonow.com/")) && !lower.contains("/pn/")) {
            return true;
        }
        if (lower.contains("blinkit.com/") && !lower.contains("/prn/")) {
            return true;
        }
        if (lower.contains("bigbasket.com/") && !lower.contains("/pd/")) {
            return true;
        }
        if (lower.contains("swiggy.com/instamart/") && lower.contains("category-listing")) {
            return true;
        }
        if (lower.contains("flipkart.com/") && (lower.contains("/pr?") || lower.contains("/pr/") || lower.contains("~cs-"))) {
            return true;
        }
        if (lower.contains("amazon.in/") && (lower.contains("/b?") || lower.contains("/b/") || lower.contains("/gp/bestsellers") || lower.contains("/gp/browse"))) {
            return true;
        }
        if (lower.contains("croma.com/") && lower.contains("/c/")) {
            return true;
        }
        if (lower.contains("jiomart.com/") && lower.contains("/c/")) {
            return true;
        }
        if (lower.contains("reliancedigital.in/") && lower.contains("/c/")) {
            return true;
        }
        if (lower.contains("snapdeal.com/products/")) {
            return true;
        }
        if (lower.contains("meesho.com/") && !lower.contains("/p/")) {
            return true;
        }

        return false;
    }

    public static String resolveIndianRetailerName(String domain) {
        if (domain == null || domain.isBlank()) {
            return null;
        }
        String lower = domain.toLowerCase(Locale.ROOT);
        for (Map.Entry<String, String> entry : DOMAIN_TO_RETAILER.entrySet()) {
            if (lower.equals(entry.getKey()) || lower.endsWith("." + entry.getKey())) {
                return entry.getValue();
            }
        }
        int dot = lower.indexOf('.');
        if (dot > 1) {
            String base = lower.substring(0, dot);
            return Character.toUpperCase(base.charAt(0)) + base.substring(1);
        }
        return lower;
    }

    public static String cleanRetailerTitle(String title) {
        if (title == null) {
            return null;
        }
        return TITLE_SUFFIX_PATTERN.matcher(title).replaceAll("").trim();
    }

    public static String normalizeCurrency(String rawCurrency, String countryCode) {
        if (rawCurrency != null && !rawCurrency.isBlank()) {
            String trimmed = rawCurrency.trim();
            if ("₹".equals(trimmed) || "INR".equalsIgnoreCase(trimmed) || "RS".equalsIgnoreCase(trimmed) || "RS.".equalsIgnoreCase(trimmed)) {
                return "INR";
            }
            if (trimmed.length() == 3) {
                return trimmed.toUpperCase(Locale.ROOT);
            }
        }
        return "in".equalsIgnoreCase(countryCode) ? "INR" : null;
    }

    public static String normalizeImageUrl(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.startsWith("//")) {
            return "https:" + trimmed;
        }
        return (trimmed.startsWith("http://") || trimmed.startsWith("https://")) ? trimmed : null;
    }
}
