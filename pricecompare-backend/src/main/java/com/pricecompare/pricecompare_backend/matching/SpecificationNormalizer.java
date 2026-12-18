package com.pricecompare.pricecompare_backend.matching;

import org.springframework.stereotype.Service;

import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Normalizes specification keys, units, quantities, and equivalent terminology
 * (e.g., "80 GSM", "80 g/m²", "80 grams per square metre" -> "80 GSM").
 * Never invents missing specifications.
 */
@Service
public class SpecificationNormalizer {

    private static final Pattern GSM_VALUE_PATTERN = Pattern.compile(
            "(?i)(\\d+(?:\\.\\d+)?)\\s*(?:gsm|g\\s*/\\s*m\\s*[²2]|grams?\\s+per\\s+square\\s+met(?:re|er)s?)"
    );
    private static final Pattern NUMBER_PATTERN = Pattern.compile("(\\d+(?:\\.\\d+)?)");
    private static final Pattern MEMORY_PATTERN = Pattern.compile("(?i)(\\d+(?:\\.\\d+)?)\\s*(tb|gb|mb)");
    private static final Pattern WEIGHT_PATTERN = Pattern.compile("(?i)(\\d+(?:\\.\\d+)?)\\s*(kg|kgs|kilograms?|g|gm|gms|grams?)\\b");
    private static final Pattern SHEET_QTY_PATTERN = Pattern.compile("(?i)(\\d+)\\s*(?:sheets?|pcs|pieces?)\\b");
    private static final Pattern REAM_PACK_PATTERN = Pattern.compile("(?i)(?:pack\\s+of\\s+(\\d+)|(\\d+)\\s*(?:reams?|packs?|boxes?|cartons?|bundles?))\\b");
    private static final Pattern DIMENSION_PATTERN = Pattern.compile(
            "(?i)(\\d+(?:\\.\\d+)?)\\s*[x×*]\\s*(\\d+(?:\\.\\d+)?)(?:\\s*[x×*]\\s*(\\d+(?:\\.\\d+)?))?\\s*(mm|cm|m|inch|inches|in)?"
    );

    private static final Map<String, String> KEY_ALIASES = Map.ofEntries(
            Map.entry("gsm", "gsm"),
            Map.entry("paper weight", "gsm"),
            Map.entry("basis weight", "gsm"),
            Map.entry("grammage", "gsm"),
            Map.entry("brand", "brand"),
            Map.entry("manufacturer", "brand"),
            Map.entry("model", "model"),
            Map.entry("model name", "model"),
            Map.entry("model number", "model"),
            Map.entry("color", "color"),
            Map.entry("colour", "color"),
            Map.entry("size", "size"),
            Map.entry("paper size", "size"),
            Map.entry("sheet size", "size"),
            Map.entry("dimensions", "dimensions"),
            Map.entry("dimension", "dimensions"),
            Map.entry("material", "material"),
            Map.entry("weight", "weight"),
            Map.entry("item weight", "weight"),
            Map.entry("pack size", "packSize"),
            Map.entry("quantity", "quantity"),
            Map.entry("number of sheets", "quantity"),
            Map.entry("ram", "ram"),
            Map.entry("storage", "storage"),
            Map.entry("processor", "processor"),
            Map.entry("display size", "displaySize"),
            Map.entry("screen size", "displaySize"),
            Map.entry("operating system", "os"),
            Map.entry("os", "os")
    );

    public String canonicalizeKey(String rawKey) {
        if (rawKey == null || rawKey.isBlank()) {
            return null;
        }
        String cleaned = rawKey.trim().toLowerCase(Locale.ROOT).replaceAll("[_\\-]+", " ").replaceAll("\\s+", " ");
        String alias = KEY_ALIASES.get(cleaned);
        if (alias != null) {
            return alias;
        }
        if (cleaned.contains("gsm") || cleaned.contains("grammage")) return "gsm";
        if (cleaned.contains("colour") || cleaned.contains("color")) return "color";
        if (cleaned.contains("dimension")) return "dimensions";
        if (cleaned.contains("material")) return "material";
        if (cleaned.contains("sheet") && cleaned.contains("size")) return "size";
        if (cleaned.contains("pack")) return "packSize";
        return cleaned;
    }

    public ExtractedSpecification normalize(String rawKey, String rawValue, String source) {
        if (rawValue == null || rawValue.isBlank()) {
            return null;
        }
        String canonicalKey = canonicalizeKey(rawKey);
        if (canonicalKey == null) {
            return null;
        }
        String original = rawValue.trim();
        String lower = original.toLowerCase(Locale.ROOT);

        return switch (canonicalKey) {
            case "gsm" -> normalizeGsm(original, lower, source);
            case "size" -> normalizePaperOrSize(original, lower, source);
            case "color" -> new ExtractedSpecification("color", capitalizeWords(original), original, source, null, null);
            case "brand" -> new ExtractedSpecification("brand", normalizeBrand(original), original, source, null, null);
            case "ram", "storage" -> normalizeMemory(canonicalKey, original, source);
            case "weight" -> normalizeWeight(original, source);
            case "dimensions" -> normalizeDimensions(original, source);
            case "quantity" -> normalizeQuantity("quantity", original, source);
            case "packSize" -> normalizeQuantity("packSize", original, source);
            default -> new ExtractedSpecification(canonicalKey, original, original, source, extractFirstNumber(original), null);
        };
    }

    private ExtractedSpecification normalizeGsm(String original, String lower, String source) {
        Matcher m = GSM_VALUE_PATTERN.matcher(lower);
        if (m.find()) {
            double val = Double.parseDouble(m.group(1));
            String formatted = (val == Math.floor(val)) ? ((long) val) + " GSM" : val + " GSM";
            return new ExtractedSpecification("gsm", formatted, original, source, val, "GSM");
        }
        Double num = extractFirstNumber(original);
        if (num != null) {
            String formatted = (num == Math.floor(num)) ? (num.longValue()) + " GSM" : num + " GSM";
            return new ExtractedSpecification("gsm", formatted, original, source, num, "GSM");
        }
        return new ExtractedSpecification("gsm", original, original, source, null, "GSM");
    }

    private ExtractedSpecification normalizePaperOrSize(String original, String lower, String source) {
        Matcher aSize = Pattern.compile("\\b(a[0-6])\\b", Pattern.CASE_INSENSITIVE).matcher(lower);
        if (aSize.find()) {
            String norm = aSize.group(1).toUpperCase(Locale.ROOT);
            return new ExtractedSpecification("size", norm, original, source, null, "PAPER_SIZE");
        }
        Matcher spacedASize = Pattern.compile("\\b(a)\\s+([0-6])\\b", Pattern.CASE_INSENSITIVE).matcher(lower);
        if (spacedASize.find() && hasPaperSizeContext(lower)) {
            String norm = "A" + spacedASize.group(2);
            return new ExtractedSpecification("size", norm, original, source, null, "PAPER_SIZE");
        }
        return new ExtractedSpecification("size", original, original, source, extractFirstNumber(original), null);
    }

    public static boolean hasPaperSizeContext(String lowerText) {
        if (lowerText == null) return false;
        return lowerText.contains("paper")
                || lowerText.contains("sheet")
                || lowerText.contains("gsm")
                || lowerText.contains("copier")
                || lowerText.contains("ream")
                || lowerText.contains("unruled")
                || lowerText.contains("ruled")
                || lowerText.contains("bond")
                || lowerText.contains("printer")
                || lowerText.contains("stationery");
    }

    private ExtractedSpecification normalizeMemory(String key, String original, String source) {
        Matcher m = MEMORY_PATTERN.matcher(original);
        if (m.find()) {
            double val = Double.parseDouble(m.group(1));
            String unit = m.group(2).toUpperCase(Locale.ROOT);
            double gbVal = switch (unit) {
                case "TB" -> val * 1024.0;
                case "MB" -> val / 1024.0;
                default -> val;
            };
            String formatted = (val == Math.floor(val) ? String.valueOf((long) val) : String.valueOf(val)) + " " + unit;
            return new ExtractedSpecification(key, formatted, original, source, gbVal, "GB");
        }
        return new ExtractedSpecification(key, original, original, source, null, null);
    }

    private ExtractedSpecification normalizeWeight(String original, String source) {
        Matcher m = WEIGHT_PATTERN.matcher(original);
        if (m.find()) {
            double val = Double.parseDouble(m.group(1));
            String u = m.group(2).toLowerCase(Locale.ROOT);
            double grams = u.startsWith("k") ? val * 1000.0 : val;
            String normUnit = u.startsWith("k") ? "kg" : "g";
            String formatted = (val == Math.floor(val) ? String.valueOf((long) val) : String.valueOf(val)) + " " + normUnit;
            return new ExtractedSpecification("weight", formatted, original, source, grams, "G");
        }
        return new ExtractedSpecification("weight", original, original, source, extractFirstNumber(original), null);
    }

    private ExtractedSpecification normalizeDimensions(String original, String source) {
        Matcher m = DIMENSION_PATTERN.matcher(original);
        if (m.find()) {
            String unit = m.group(4) != null ? m.group(4).toLowerCase(Locale.ROOT) : "mm";
            String norm = m.group(1) + " x " + m.group(2)
                    + (m.group(3) != null ? " x " + m.group(3) : "") + " " + unit;
            return new ExtractedSpecification("dimensions", norm, original, source, null, unit.toUpperCase(Locale.ROOT));
        }
        return new ExtractedSpecification("dimensions", original, original, source, null, null);
    }

    private ExtractedSpecification normalizeQuantity(String key, String original, String source) {
        Matcher sheets = SHEET_QTY_PATTERN.matcher(original);
        if (sheets.find()) {
            double val = Double.parseDouble(sheets.group(1));
            return new ExtractedSpecification(key, ((long) val) + " sheets", original, source, val, "SHEETS");
        }
        Matcher reams = REAM_PACK_PATTERN.matcher(original);
        if (reams.find()) {
            String g = reams.group(1) != null ? reams.group(1) : reams.group(2);
            double val = Double.parseDouble(g);
            String lower = original.toLowerCase(Locale.ROOT);
            String unit = lower.contains("ream") ? "REAM"
                    : lower.contains("carton") ? "CARTON"
                    : lower.contains("bundle") ? "BUNDLE"
                    : "PACK";
            return new ExtractedSpecification(key, ((long) val) + " " + unit.toLowerCase(Locale.ROOT) + (val > 1 ? "s" : ""), original, source, val, unit);
        }
        Double num = extractFirstNumber(original);
        return new ExtractedSpecification(key, original, original, source, num, num != null ? "UNITS" : null);
    }

    private static String normalizeBrand(String raw) {
        String trimmed = raw.trim();
        if (trimmed.equalsIgnoreCase("jk")) return "JK";
        if (trimmed.equalsIgnoreCase("tnpl")) return "TNPL";
        if (trimmed.equalsIgnoreCase("hp")) return "HP";
        return capitalizeWords(trimmed);
    }

    private static String capitalizeWords(String s) {
        String[] parts = s.trim().split("\\s+");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) sb.append(' ');
            String p = parts[i];
            if (p.length() <= 2 && p.equals(p.toUpperCase(Locale.ROOT))) {
                sb.append(p);
            } else if (!p.isEmpty()) {
                sb.append(Character.toUpperCase(p.charAt(0))).append(p.substring(1).toLowerCase(Locale.ROOT));
            }
        }
        return sb.toString();
    }

    private static Double extractFirstNumber(String s) {
        Matcher m = NUMBER_PATTERN.matcher(s);
        if (m.find()) {
            try {
                return Double.parseDouble(m.group(1));
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }
}
