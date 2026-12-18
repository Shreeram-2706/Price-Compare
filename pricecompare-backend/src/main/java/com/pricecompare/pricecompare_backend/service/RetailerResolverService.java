package com.pricecompare.pricecompare_backend.service;

import com.pricecompare.pricecompare_backend.entity.Retailer;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderProduct;
import com.pricecompare.pricecompare_backend.repository.RetailerRepository;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

@Service
public class RetailerResolverService {
    private static final int MAX_NAME_LENGTH = 150;
    private static final int MAX_DOMAIN_LENGTH = 255;
    private static final String PLACEHOLDER_DOMAIN_PREFIX = "merchant:";

    private record RetailerIdentity(String name, String domain) {}

    private static final List<RetailerIdentity> KNOWN_RETAILERS = List.of(
            new RetailerIdentity("Amazon India", "amazon.in"),
            new RetailerIdentity("Flipkart", "flipkart.com"),
            new RetailerIdentity("Meesho", "meesho.com"),
            new RetailerIdentity("Snapdeal", "snapdeal.com"),
            new RetailerIdentity("Tata CLiQ", "tatacliq.com"),
            new RetailerIdentity("JioMart", "jiomart.com"),
            new RetailerIdentity("Croma", "croma.com"),
            new RetailerIdentity("Reliance Digital", "reliancedigital.in"),
            new RetailerIdentity("Myntra", "myntra.com"),
            new RetailerIdentity("Nykaa", "nykaa.com"),
            new RetailerIdentity("Apple India", "apple.com"),
            new RetailerIdentity("Vijay Sales", "vijaysales.com"),
            new RetailerIdentity("Swiggy Instamart", "swiggy.com"),
            new RetailerIdentity("Blinkit", "blinkit.com"),
            new RetailerIdentity("Zepto", "zeptonow.com"),
            new RetailerIdentity("Poorvika", "poorvika.com"),
            new RetailerIdentity("Sangeetha Mobiles", "sangeethamobiles.com"),
            new RetailerIdentity("Pai International", "paiinternational.in"),
            new RetailerIdentity("IndiaMART", "indiamart.com"),
            new RetailerIdentity("TradeIndia", "tradeindia.com"),
            new RetailerIdentity("ExportersIndia", "exportersindia.com"),
            new RetailerIdentity("Moglix", "moglix.com"),
            new RetailerIdentity("Industrybuying", "industrybuying.com"),
            new RetailerIdentity("L&T-SuFin", "lntsufin.com"),
            new RetailerIdentity("Tolexo", "tolexo.com"),
            new RetailerIdentity("SupplyVan", "supplyvan.com"),
            new RetailerIdentity("ShakeDeal", "shakedeal.com"),
            new RetailerIdentity("Udaan", "udaan.com"),
            new RetailerIdentity("Power2SME", "power2sme.com"),
            new RetailerIdentity("GeM Portal", "gem.gov.in"),
            new RetailerIdentity("Milton India", "milton.in"),
            new RetailerIdentity("BigBasket", "bigbasket.com"),
            new RetailerIdentity("AJIO", "ajio.com"),
            new RetailerIdentity("FirstCry", "firstcry.com"),
            new RetailerIdentity("Pepperfry", "pepperfry.com"),
            new RetailerIdentity("Urban Ladder", "urbanladder.com"),
            new RetailerIdentity("IKEA India", "ikea.com"),
            new RetailerIdentity("Lenskart", "lenskart.com"),
            new RetailerIdentity("Decathlon India", "decathlon.in"),
            new RetailerIdentity("boAt", "boat-lifestyle.com"),
            new RetailerIdentity("Noise", "gonoise.com"),
            new RetailerIdentity("Samsung India", "samsung.com"),
            new RetailerIdentity("Xiaomi India", "mi.com"),
            new RetailerIdentity("Vivo India", "vivo.com"),
            new RetailerIdentity("OnePlus India", "oneplus.in"),
            new RetailerIdentity("Realme India", "realme.com"),
            new RetailerIdentity("OPPO India", "oppo.com"),
            new RetailerIdentity("Dell India", "dell.com"),
            new RetailerIdentity("HP India", "hp.com"),
            new RetailerIdentity("Lenovo India", "lenovo.com"),
            new RetailerIdentity("ASUS India", "asus.com"),
            new RetailerIdentity("Acer India", "acer.com"),
            new RetailerIdentity("Cello World", "celloworld.com"),
            new RetailerIdentity("Bajaj Electronics", "bajajelectronics.com"),
            new RetailerIdentity("Tata 1mg", "1mg.com"),
            new RetailerIdentity("PharmEasy", "pharmeasy.in"),
            new RetailerIdentity("Apollo Pharmacy", "apollopharmacy.in"),
            new RetailerIdentity("Netmeds", "netmeds.com"),
            new RetailerIdentity("ShopClues", "shopclues.com")
    );

    private static final Map<String, RetailerIdentity> RETAILER_ALIASES =
            Map.ofEntries(
                    Map.entry("amazon", new RetailerIdentity("Amazon India", "amazon.in")),
                    Map.entry("amazon india", new RetailerIdentity("Amazon India", "amazon.in")),
                    Map.entry("amazon in", new RetailerIdentity("Amazon India", "amazon.in")),

                    Map.entry("flipkart", new RetailerIdentity("Flipkart", "flipkart.com")),
                    Map.entry("flipkart com", new RetailerIdentity("Flipkart", "flipkart.com")),
                    Map.entry("flipkart internet", new RetailerIdentity("Flipkart", "flipkart.com")),

                    Map.entry("meesho", new RetailerIdentity("Meesho", "meesho.com")),
                    Map.entry("meesho com", new RetailerIdentity("Meesho", "meesho.com")),

                    Map.entry("snapdeal", new RetailerIdentity("Snapdeal", "snapdeal.com")),
                    Map.entry("snapdeal com", new RetailerIdentity("Snapdeal", "snapdeal.com")),

                    Map.entry("tata cliq", new RetailerIdentity("Tata CLiQ", "tatacliq.com")),
                    Map.entry("tatacliq", new RetailerIdentity("Tata CLiQ", "tatacliq.com")),
                    Map.entry("tatacliq com", new RetailerIdentity("Tata CLiQ", "tatacliq.com")),
                    Map.entry("tata cliq com", new RetailerIdentity("Tata CLiQ", "tatacliq.com")),
                    Map.entry("tata cliq luxury", new RetailerIdentity("Tata CLiQ", "tatacliq.com")),

                    Map.entry("jiomart", new RetailerIdentity("JioMart", "jiomart.com")),
                    Map.entry("jio mart", new RetailerIdentity("JioMart", "jiomart.com")),
                    Map.entry("jiomart com", new RetailerIdentity("JioMart", "jiomart.com")),
                    Map.entry("jiomart electronic", new RetailerIdentity("JioMart", "jiomart.com")),
                    Map.entry("jiomart digital", new RetailerIdentity("JioMart", "jiomart.com")),

                    Map.entry("croma", new RetailerIdentity("Croma", "croma.com")),
                    Map.entry("croma com", new RetailerIdentity("Croma", "croma.com")),
                    Map.entry("croma retail", new RetailerIdentity("Croma", "croma.com")),

                    Map.entry("reliance digital", new RetailerIdentity("Reliance Digital", "reliancedigital.in")),
                    Map.entry("reliance digital in", new RetailerIdentity("Reliance Digital", "reliancedigital.in")),
                    Map.entry("reliance digital online", new RetailerIdentity("Reliance Digital", "reliancedigital.in")),
                    Map.entry("reliancedigital", new RetailerIdentity("Reliance Digital", "reliancedigital.in")),
                    Map.entry("reliancedigital in", new RetailerIdentity("Reliance Digital", "reliancedigital.in")),

                    Map.entry("myntra", new RetailerIdentity("Myntra", "myntra.com")),
                    Map.entry("myntra com", new RetailerIdentity("Myntra", "myntra.com")),

                    Map.entry("nykaa", new RetailerIdentity("Nykaa", "nykaa.com")),
                    Map.entry("nykaa com", new RetailerIdentity("Nykaa", "nykaa.com")),
                    Map.entry("nykaa fashion", new RetailerIdentity("Nykaa", "nykaa.com")),

                    Map.entry("apple", new RetailerIdentity("Apple India", "apple.com")),
                    Map.entry("apple india", new RetailerIdentity("Apple India", "apple.com")),
                    Map.entry("vijay sales", new RetailerIdentity("Vijay Sales", "vijaysales.com")),
                    Map.entry("swiggy", new RetailerIdentity("Swiggy Instamart", "swiggy.com")),
                    Map.entry("swiggy instamart", new RetailerIdentity("Swiggy Instamart", "swiggy.com")),
                    Map.entry("instamart", new RetailerIdentity("Swiggy Instamart", "swiggy.com")),
                    Map.entry("blinkit", new RetailerIdentity("Blinkit", "blinkit.com")),
                    Map.entry("zepto", new RetailerIdentity("Zepto", "zeptonow.com")),
                    Map.entry("poorvika", new RetailerIdentity("Poorvika", "poorvika.com")),
                    Map.entry("poorvika mobile", new RetailerIdentity("Poorvika", "poorvika.com")),
                    Map.entry("poorvika mobiles", new RetailerIdentity("Poorvika", "poorvika.com")),
                    Map.entry("sangeetha mobiles", new RetailerIdentity("Sangeetha Mobiles", "sangeethamobiles.com")),
                    Map.entry("pai international", new RetailerIdentity("Pai International", "paiinternational.in")),
                    Map.entry("paiinternational", new RetailerIdentity("Pai International", "paiinternational.in")),
                    Map.entry("indiamart", new RetailerIdentity("IndiaMART", "indiamart.com")),
                    Map.entry("indiamart com", new RetailerIdentity("IndiaMART", "indiamart.com")),
                    Map.entry("tradeindia", new RetailerIdentity("TradeIndia", "tradeindia.com")),
                    Map.entry("tradeindia com", new RetailerIdentity("TradeIndia", "tradeindia.com")),
                    Map.entry("exportersindia", new RetailerIdentity("ExportersIndia", "exportersindia.com")),
                    Map.entry("moglix", new RetailerIdentity("Moglix", "moglix.com")),
                    Map.entry("industrybuying", new RetailerIdentity("Industrybuying", "industrybuying.com")),
                    Map.entry("l&t sufin", new RetailerIdentity("L&T-SuFin", "lntsufin.com")),
                    Map.entry("lntsufin", new RetailerIdentity("L&T-SuFin", "lntsufin.com")),
                    Map.entry("tolexo", new RetailerIdentity("Tolexo", "tolexo.com")),
                    Map.entry("supplyvan", new RetailerIdentity("SupplyVan", "supplyvan.com")),
                    Map.entry("shakedeal", new RetailerIdentity("ShakeDeal", "shakedeal.com")),
                    Map.entry("udaan", new RetailerIdentity("Udaan", "udaan.com")),
                    Map.entry("power2sme", new RetailerIdentity("Power2SME", "power2sme.com")),
                    Map.entry("gem", new RetailerIdentity("GeM Portal", "gem.gov.in")),
                    Map.entry("milton", new RetailerIdentity("Milton India", "milton.in")),
                    Map.entry("milton in", new RetailerIdentity("Milton India", "milton.in")),
                    Map.entry("bigbasket", new RetailerIdentity("BigBasket", "bigbasket.com")),
                    Map.entry("ajio", new RetailerIdentity("AJIO", "ajio.com")),
                    Map.entry("firstcry", new RetailerIdentity("FirstCry", "firstcry.com")),
                    Map.entry("pepperfry", new RetailerIdentity("Pepperfry", "pepperfry.com")),
                    Map.entry("urban ladder", new RetailerIdentity("Urban Ladder", "urbanladder.com")),
                    Map.entry("ikea", new RetailerIdentity("IKEA India", "ikea.com")),
                    Map.entry("lenskart", new RetailerIdentity("Lenskart", "lenskart.com")),
                    Map.entry("decathlon", new RetailerIdentity("Decathlon India", "decathlon.in")),
                    Map.entry("boat", new RetailerIdentity("boAt", "boat-lifestyle.com")),
                    Map.entry("noise", new RetailerIdentity("Noise", "gonoise.com")),
                    Map.entry("samsung", new RetailerIdentity("Samsung India", "samsung.com")),
                    Map.entry("samsung india", new RetailerIdentity("Samsung India", "samsung.com")),
                    Map.entry("xiaomi", new RetailerIdentity("Xiaomi India", "mi.com")),
                    Map.entry("mi", new RetailerIdentity("Xiaomi India", "mi.com")),
                    Map.entry("oneplus", new RetailerIdentity("OnePlus India", "oneplus.in")),
                    Map.entry("dell", new RetailerIdentity("Dell India", "dell.com")),
                    Map.entry("hp", new RetailerIdentity("HP India", "hp.com")),
                    Map.entry("hp store", new RetailerIdentity("HP India", "hp.com")),
                    Map.entry("lenovo", new RetailerIdentity("Lenovo India", "lenovo.com")),
                    Map.entry("asus", new RetailerIdentity("ASUS India", "asus.com")),
                    Map.entry("acer", new RetailerIdentity("Acer India", "acer.com")),
                    Map.entry("cello", new RetailerIdentity("Cello World", "celloworld.com")),
                    Map.entry("bajaj electronics", new RetailerIdentity("Bajaj Electronics", "bajajelectronics.com")),
                    Map.entry("1mg", new RetailerIdentity("Tata 1mg", "1mg.com")),
                    Map.entry("tata 1mg", new RetailerIdentity("Tata 1mg", "1mg.com")),
                    Map.entry("pharmeasy", new RetailerIdentity("PharmEasy", "pharmeasy.in")),
                    Map.entry("apollo pharmacy", new RetailerIdentity("Apollo Pharmacy", "apollopharmacy.in")),
                    Map.entry("netmeds", new RetailerIdentity("Netmeds", "netmeds.com")),
                    Map.entry("shopclues", new RetailerIdentity("ShopClues", "shopclues.com"))
            );

    private final RetailerRepository retailerRepository;

    public RetailerResolverService(RetailerRepository retailerRepository) {
        this.retailerRepository = retailerRepository;
    }

    @Transactional
    public Retailer resolve(ProviderProduct product) {
        if (product == null || !hasText(product.merchantName())) {
            return null;
        }

        String merchantName = collapseSpaces(product.merchantName());
        String normalizedName = normalizeName(merchantName);

        if (normalizedName.isEmpty()) {
            return null;
        }

        String providerDomain = normalizeDomain(product.merchantDomain());
        if (providerDomain == null) {
            providerDomain = normalizeDomain(product.productUrl());
        }

        RetailerIdentity knownIdentity = findKnownIdentity(normalizedName, providerDomain);

        if (knownIdentity != null) {
            if (providerDomain == null || domainMatches(providerDomain, knownIdentity.domain())) {
                return findOrCreate(knownIdentity.name(), knownIdentity.domain());
            }

            return findOrCreate(merchantName, providerDomain);
        }

        if (providerDomain != null) {
            return findOrCreate(merchantName, providerDomain);
        }

        String truncatedName = limit(merchantName, MAX_NAME_LENGTH);
        Optional<Retailer> byName = retailerRepository.findByNameIgnoreCase(truncatedName);
        if (byName.isPresent()) {
            return byName.get();
        }

        String placeholderDomain = buildPlaceholderDomain(normalizedName);
        return findOrCreate(truncatedName, placeholderDomain);
    }

    private RetailerIdentity findKnownIdentity(String normalizedName, String providerDomain) {
        RetailerIdentity exactAlias = RETAILER_ALIASES.get(normalizedName);
        if (exactAlias != null) {
            return exactAlias;
        }

        if (providerDomain != null) {
            for (RetailerIdentity known : KNOWN_RETAILERS) {
                if (domainMatches(providerDomain, known.domain())) {
                    return known;
                }
            }
        }

        for (Map.Entry<String, RetailerIdentity> entry : RETAILER_ALIASES.entrySet()) {
            String alias = entry.getKey();
            if (normalizedName.startsWith(alias + " ")) {
                return entry.getValue();
            }
        }
        return null;
    }

    private Retailer findOrCreate(String rawName, String domain) {
        String name = limit(collapseSpaces(rawName), MAX_NAME_LENGTH);
        String targetDomain = limit(domain, MAX_DOMAIN_LENGTH);

        Optional<Retailer> byDomain = retailerRepository.findByDomainIgnoreCase(targetDomain);

        if (byDomain.isPresent()) {
            return byDomain.get();
        }

        Optional<Retailer> byName = retailerRepository.findByNameIgnoreCase(name);

        if (byName.isPresent()) {
            Retailer existing = byName.get();
            if (isPlaceholderDomain(existing.getDomain())
                    && !isPlaceholderDomain(targetDomain)
                    && !retailerRepository.existsByDomainIgnoreCase(targetDomain)) {
                existing.setDomain(targetDomain);
                return retailerRepository.save(existing);
            }
            return existing;
        }

        Retailer retailer = new Retailer();
        retailer.setName(name);
        retailer.setDomain(targetDomain);
        retailer.setActive(true);

        try {
            return retailerRepository.save(retailer);
        } catch (DataIntegrityViolationException exception) {
            return retailerRepository.findByDomainIgnoreCase(targetDomain)
                    .or(() -> retailerRepository.findByNameIgnoreCase(name))
                    .orElseThrow(() -> exception);
        }
    }

    private boolean domainMatches(String candidateDomain, String canonicalDomain) {
        return candidateDomain.equals(canonicalDomain) || candidateDomain.endsWith("." + canonicalDomain);
    }

    private boolean isPlaceholderDomain(String domain) {
        return domain != null && domain.startsWith(PLACEHOLDER_DOMAIN_PREFIX);
    }

    private String buildPlaceholderDomain(String normalizedName) {
        String slug = normalizedName.replace(' ', '-');
        return limit(PLACEHOLDER_DOMAIN_PREFIX + slug, MAX_DOMAIN_LENGTH);
    }

    private String collapseSpaces(String value) {
        return value.trim().replaceAll("\\s+", " ");
    }

    private String limit(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength);
    }

    private String normalizeName(String value) {
        return value == null
                ? ""
                : value.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", " ")
                .trim()
                .replaceAll("\\s+", " ");
    }

    private String normalizeDomain(String rawDomain) {
        if (!hasText(rawDomain)) {
            return null;
        }

        try {
            String value = rawDomain.trim();

            if (!value.startsWith("http://") && !value.startsWith("https://")) {
                value = "https://" + value;
            }

            String host = URI.create(value).getHost();
            if (!hasText(host)) {
                return null;
            }

            host = host.toLowerCase(Locale.ROOT);

            if (host.startsWith("www.")) {
                host = host.substring(4);
            }

            if (host.equals("google.com") || host.endsWith(".google.com") || host.equals("google.co.in") || host.endsWith(".google.co.in")) {
                return null;
            }

            if (!host.contains(".") || host.contains(" ")) {
                return null;
            }
            return host;

        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }
}
