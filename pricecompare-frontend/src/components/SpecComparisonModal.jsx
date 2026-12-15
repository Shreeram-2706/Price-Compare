import { useMemo, useState } from "react";

const CANONICAL_SPEC_RULES = [
  { label: "Processor", keywords: ["processor", "cpu", "chipset", "soc"] },
  { label: "RAM", keywords: ["ram", "memory installed", "system memory"] },
  { label: "Storage", keywords: ["storage", "rom", "ssd", "hdd", "hard drive", "internal memory"] },
  { label: "Display Size", keywords: ["display size", "screen size", "display", "screen"] },
  { label: "Dimensions", keywords: ["dimensions", "dimension", "product dimensions", "item dimensions"] },
  { label: "Weight", keywords: ["weight", "item weight", "net weight"] },
  { label: "Capacity", keywords: ["capacity", "volume", "bottle capacity"] },
  { label: "Battery", keywords: ["battery", "battery capacity", "max battery"] },
  { label: "Material", keywords: ["material", "material type", "body material"] },
  { label: "Connectivity", keywords: ["connectivity", "wireless", "bluetooth", "wi-fi", "wifi"] },
  { label: "Resolution", keywords: ["resolution", "camera resolution", "megapixel"] },
  { label: "Operating System", keywords: ["operating system", "os"] },
  { label: "Warranty", keywords: ["warranty"] },
  { label: "Color", keywords: ["color", "colour"] },
  { label: "Brand", keywords: ["brand", "brand name", "manufacturer"] },
  { label: "Model", keywords: ["model", "model name", "model number", "part number"] },
];

const MEASUREMENT_ONLY_LABELS = new Set([
  "Processor",
  "RAM",
  "Storage",
  "Display Size",
  "Dimensions",
  "Weight",
  "Capacity",
  "Battery",
  "Resolution",
]);

const BOOLEAN_VALUE_PATTERN = /^(?:yes|no|true|false)$/i;

const PRIORITY_SPEC_ORDER = CANONICAL_SPEC_RULES.map((rule) => rule.label);

const KNOWN_BRANDS = [
  "apple", "samsung", "vivo", "oppo", "realme", "xiaomi", "redmi", "poco",
  "oneplus", "motorola", "nokia", "google", "dell", "hp", "lenovo", "asus",
  "acer", "msi", "milton", "cello", "noise", "boat", "jbl", "sony", "lg",
  "qubo", "tp-link", "d-link", "hikvision", "cp plus", "zicom", "vicks",
];

const NON_MODEL_UNITS = /^\d+(?:\.\d+)?(?:g|gb|tb|mb|ml|l|kg|mah|w|hz|mp|k|px|fps|rpm|va|ah|cm|mm|ft|in|inch)$/i;

function matchesKeywordBoundary(lowerKey, keyword) {
  if (lowerKey === keyword) return true;
  const escaped = keyword.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
  return new RegExp(`\\b${escaped}\\b`, "i").test(lowerKey);
}

function normalizeSpecKey(rawKey, rawValue = "") {
  if (!rawKey) return null;
  const cleaned = rawKey.trim().replace(/\s+/g, " ");
  const lower = cleaned.toLowerCase();
  const isBooleanVal = BOOLEAN_VALUE_PATTERN.test(String(rawValue).trim());

  for (const rule of CANONICAL_SPEC_RULES) {
    if (isBooleanVal && MEASUREMENT_ONLY_LABELS.has(rule.label)) {
      continue;
    }
    if (
      rule.label === "Display Size" &&
      (lower.includes("type") || lower.includes("touch") || lower.includes("refresh") || lower.includes("feature"))
    ) {
      continue;
    }
    for (const kw of rule.keywords) {
      if (matchesKeywordBoundary(lower, kw)) {
        return rule.label;
      }
    }
  }
  return cleaned;
}

function normalizeValueForComparison(value) {
  if (!value) return "";
  let s = String(value)
    .toLowerCase()
    .trim()
    .replace(/[–—]/g, "-")
    .replace(/inches|inch|"/g, "in")
    .replace(/\b(hours|hour|hrs|hr)\b/g, "hr")
    .replace(/\b(milliliters?|millilitres?)\b/g, "ml")
    .replace(/\b(grams?|gms?)\b/g, "g")
    .replace(/\b(kilograms?|kgs?)\b/g, "kg")
    .replace(/\b(pieces?|pcs?)\b/g, "pcs");

  s = s.replace(/(\d+(?:\.\d+)?)\s*(litres?|liters?|l)\b/g, (_, num) => {
    const ml = Math.round(parseFloat(num) * 1000);
    return `${ml}ml`;
  });

  // Collapse spacing and separator characters so "16GB" === "16 GB", "512GB" === "512 GB", "Wi-Fi" === "WiFi"
  return s.replace(/[\s,_-]+/g, "");
}

function extractSpecsFromText(offer) {
  const map = {};
  const text = `${offer.productName || ""} ${offer.description || ""}`;

  const cpuMatch = text.match(
    /\b((?:intel\s+core\s+)?i[3579](?:-\d{4,5}[a-z]{0,2})?|amd\s+ryzen\s+[3579](?:\s+\d{4}[a-z]*)?|ryzen\s+[3579]|apple\s+m[1-5](?:\s+(?:pro|max|ultra))?|snapdragon\s+\d+[a-z]?|dimensity\s+\d+|helio\s+[a-z]?\d+)\b/i
  );
  if (cpuMatch) map.Processor = cpuMatch[1].trim();

  const ramMatch = text.match(/\b(\d{1,3}\s*GB)\s*(?:DDR\d[A-Z]*\s*)?RAM\b/i);
  if (ramMatch) map.RAM = ramMatch[1].toUpperCase().replace(/\s+/g, " ");

  const storageMatch = text.match(/\b(\d{1,4}\s*(?:GB|TB))\s*(?:NVMe\s*|PCIe\s*)?(?:SSD|HDD|ROM|Storage|Internal)\b/i);
  if (storageMatch) map.Storage = storageMatch[1].toUpperCase().replace(/\s+/g, " ");

  const dimMatch = text.match(/\b(\d+(?:\.\d+)?\s*[x×]\s*\d+(?:\.\d+)?(?:\s*[x×]\s*\d+(?:\.\d+)?)?\s*(?:cm|mm|in|inches)?)\b/i);
  if (dimMatch) map.Dimensions = dimMatch[1].trim();

  const displayMatch = text.match(/\b(\d{1,2}(?:\.\d+)?\s*(?:inch|inches|"))\b/i);
  if (displayMatch) map["Display Size"] = displayMatch[1].trim();

  const batteryMatch = text.match(/\b(\d{3,5}\s*mAh)\b/i);
  if (batteryMatch) map.Battery = batteryMatch[1].replace(/\s+/g, "");

  const capMatch = text.match(/\b(\d+(?:\.\d+)?\s*(?:ml|litres?|liters?|l))\b/i);
  if (capMatch) map.Capacity = capMatch[1].trim();

  return map;
}

function getNormalizedOfferSpecs(offer) {
  const normalized = {};
  const rawEntries = Object.entries(offer.specifications || {});
  for (const [k, v] of rawEntries) {
    if (!v || !String(v).trim()) continue;
    const strVal = String(v).trim();
    const key = normalizeSpecKey(k, strVal);
    if (key && (!normalized[key] || strVal.length > normalized[key].length)) {
      normalized[key] = strVal;
    }
  }

  const fallback = extractSpecsFromText(offer);
  for (const [k, v] of Object.entries(fallback)) {
    if (!normalized[k]) {
      normalized[k] = v;
    }
  }
  return normalized;
}

function extractOfferModelSignature(offer, normalizedSpecs) {
  const titleLower = (offer.productName || "").toLowerCase();
  const brandFromSpec = (normalizedSpecs.Brand || "").toLowerCase().trim();
  const brand =
    KNOWN_BRANDS.find((b) => titleLower.includes(b) || brandFromSpec.includes(b)) || null;

  const tokens = titleLower.replace(/[^a-z0-9\s]/g, " ").split(/\s+/).filter(Boolean);
  const modelCodes = tokens.filter(
    (t) => /[a-z]/.test(t) && /\d/.test(t) && !NON_MODEL_UNITS.test(t)
  );

  // Detect generation numbers right after known model families (e.g. "iphone 15" vs "iphone 17")
  const genMatch = titleLower.match(/\b(?:iphone|galaxy\s+[sa]|inspiron|pavilion|redmi\s+note|pixel)\s+(\d{1,2})\b/i);
  const generation = genMatch ? genMatch[1] : null;

  return { brand, modelCodes, generation, tokens: new Set(tokens) };
}

export function assessComparisonCompatibility(offers) {
  if (!offers || offers.length < 2) {
    return { compatible: true, reason: null };
  }

  const signatures = offers.map((offer) =>
    extractOfferModelSignature(offer, getNormalizedOfferSpecs(offer))
  );

  const brands = new Set(signatures.map((s) => s.brand).filter(Boolean));
  if (brands.size > 1) {
    return {
      compatible: false,
      reason: `Incompatible brands selected (${Array.from(brands).join(" vs ")}). Compare products within the same brand/model family.`,
    };
  }

  const generations = new Set(signatures.map((s) => s.generation).filter(Boolean));
  if (generations.size > 1) {
    return {
      compatible: false,
      reason: `Incompatible model generations selected (${Array.from(generations).join(" vs ")}).`,
    };
  }

  const codeGroups = signatures.map((s) => s.modelCodes).filter((arr) => arr.length > 0);
  if (codeGroups.length >= 2) {
    const baseline = codeGroups[0];
    for (let i = 1; i < codeGroups.length; i++) {
      const hasOverlap = codeGroups[i].some((code) => baseline.includes(code));
      if (!hasOverlap) {
        return {
          compatible: false,
          reason: `Incompatible model codes detected (${baseline.join(", ")} vs ${codeGroups[i].join(", ")}).`,
        };
      }
    }
  }

  // Ensure meaningful word overlap when neither brand nor model codes caught a category mismatch.
  if (brands.size === 0 && codeGroups.length < 2) {
    const baseTokens = new Set([...signatures[0].tokens].filter((t) => t.length >= 3));
    for (let i = 1; i < signatures.length; i++) {
      const overlap = [...signatures[i].tokens].filter((t) => baseTokens.has(t));
      if (overlap.length === 0) {
        return {
          compatible: false,
          reason: "Selected items appear to be completely different product models.",
        };
      }
    }
  }

  return { compatible: true, reason: null };
}

export function buildSpecComparisonMatrix(offers) {
  const offerSpecs = offers.map((offer) => getNormalizedOfferSpecs(offer));
  const allKeys = new Set();

  for (const specMap of offerSpecs) {
    for (const key of Object.keys(specMap)) {
      allKeys.add(key);
    }
  }

  // Always include key procurement technical attributes if at least one spec exists anywhere
  for (const coreKey of ["Processor", "RAM", "Storage", "Dimensions"]) {
    if (allKeys.size > 0) {
      allKeys.add(coreKey);
    }
  }

  const sortedKeys = Array.from(allKeys).sort((a, b) => {
    const idxA = PRIORITY_SPEC_ORDER.indexOf(a);
    const idxB = PRIORITY_SPEC_ORDER.indexOf(b);
    if (idxA !== -1 && idxB !== -1) return idxA - idxB;
    if (idxA !== -1) return -1;
    if (idxB !== -1) return 1;
    return a.localeCompare(b);
  });

  const rows = sortedKeys.map((attribute) => {
    const values = offerSpecs.map((map) => map[attribute] || null);
    const nonEmptyNormalized = values
      .filter(Boolean)
      .map((v) => normalizeValueForComparison(v))
      .filter(Boolean);
    const distinctCount = new Set(nonEmptyNormalized).size;
    const missingCount = values.filter((v) => !v).length;

    return {
      attribute,
      values,
      hasDifference: distinctCount > 1,
      hasMissing: missingCount > 0,
      allMissing: missingCount === values.length,
    };
  });

  // Hide core keys that were missing from EVERY single offer unless every row is kept
  const meaningfulRows = rows.filter((row) => !row.allMissing);
  const diffCount = meaningfulRows.filter((r) => r.hasDifference).length;
  const missingCellsCount = meaningfulRows.reduce(
    (sum, r) => sum + r.values.filter((v) => !v).length,
    0
  );

  return {
    rows: meaningfulRows,
    diffCount,
    missingCellsCount,
    offerSpecCounts: offerSpecs.map((map) => Object.keys(map).length),
  };
}

function formatCurrency(price, currency = "INR") {
  if (price == null) return "Price on Request";
  try {
    return new Intl.NumberFormat("en-IN", {
      style: "currency",
      currency,
      maximumFractionDigits: 2,
    }).format(price);
  } catch {
    return `${currency} ${price}`;
  }
}

export default function SpecComparisonModal({
  offers,
  onRemoveOffer,
  onClose,
}) {
  const [viewMode, setViewMode] = useState("ALL"); // ALL | DIFFS | MISSING

  const compatibility = useMemo(
    () => assessComparisonCompatibility(offers),
    [offers]
  );

  const matrix = useMemo(
    () => buildSpecComparisonMatrix(offers),
    [offers]
  );

  const visibleRows = useMemo(() => {
    if (viewMode === "DIFFS") {
      return matrix.rows.filter((r) => r.hasDifference);
    }
    if (viewMode === "MISSING") {
      return matrix.rows.filter((r) => r.hasMissing);
    }
    return matrix.rows;
  }, [matrix.rows, viewMode]);

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/45 p-4 backdrop-blur-xs"
      role="dialog"
      aria-modal="true"
      aria-label="Technical specification comparison"
    >
      <div className="animate-pop-in flex max-h-[90vh] w-full max-w-6xl flex-col overflow-hidden rounded-3xl border border-slate-200 bg-white shadow-2xl">
        {/* Header */}
        <div className="flex flex-wrap items-center justify-between gap-4 border-b border-slate-200/80 bg-[#f8fffe] px-6 py-4">
          <div>
            <h2 className="text-lg font-extrabold tracking-tight text-slate-900">
              Technical Specification Comparison
            </h2>
            <p className="mt-0.5 text-xs font-medium text-slate-500">
              Comparing {offers.length} selected offers ·{" "}
              <span className="font-bold text-[#0f766e]">
                {matrix.diffCount} difference{matrix.diffCount === 1 ? "" : "s"}
              </span>{" "}
              ·{" "}
              <span className="font-bold text-amber-700">
                {matrix.missingCellsCount} missing spec{matrix.missingCellsCount === 1 ? "" : "s"}
              </span>
            </p>
          </div>

          <div className="flex flex-wrap items-center gap-2">
            <div className="inline-flex rounded-full border border-slate-200 bg-white p-1 text-[11px] font-semibold">
              {[
                { id: "ALL", label: `All Specs (${matrix.rows.length})` },
                { id: "DIFFS", label: `Differences (${matrix.diffCount})` },
                { id: "MISSING", label: "Missing Specs" },
              ].map((tab) => (
                <button
                  key={tab.id}
                  type="button"
                  onClick={() => setViewMode(tab.id)}
                  className={`rounded-full px-3 py-1 transition-colors ${
                    viewMode === tab.id
                      ? "bg-[#14b8a6] font-bold text-white"
                      : "text-slate-600 hover:text-slate-900"
                  }`}
                >
                  {tab.label}
                </button>
              ))}
            </div>

            <button
              type="button"
              onClick={onClose}
              className="rounded-full border border-slate-200 bg-white px-3.5 py-1.5 text-xs font-bold text-slate-700 transition-colors hover:border-slate-300 hover:bg-slate-50"
            >
              Close
            </button>
          </div>
        </div>

        {/* Body */}
        <div className="flex-1 overflow-auto p-6">
          {!compatibility.compatible && (
            <div className="mb-5 rounded-2xl border border-rose-200 bg-rose-50 px-5 py-4 text-sm text-rose-800">
              <p className="font-extrabold">Incompatible Models Detected</p>
              <p className="mt-1 text-xs font-medium text-rose-700">
                {compatibility.reason} Remove an incompatible item below to compare specifications validly.
              </p>
            </div>
          )}

          <div className="overflow-x-auto rounded-2xl border border-slate-200">
            <table className="w-full min-w-[680px] border-collapse text-left text-xs">
              <thead>
                <tr className="border-b border-slate-200 bg-slate-50/80 align-top">
                  <th className="w-48 px-4 py-4 font-extrabold text-slate-700">
                    Attribute
                  </th>

                  {offers.map((offer, idx) => (
                    <th key={offer.offerId ?? `${offer.retailer}-${idx}`} className="min-w-52 border-l border-slate-200 px-4 py-4 font-normal">
                      <div className="flex items-start justify-between gap-2">
                        <span className="inline-flex rounded-md border border-slate-200 bg-white px-2 py-0.5 text-[11px] font-bold text-slate-800">
                          {offer.retailer}
                        </span>
                        <button
                          type="button"
                          onClick={() => onRemoveOffer(offer)}
                          className="text-[11px] font-semibold text-slate-400 hover:text-rose-600"
                        >
                          Remove
                        </button>
                      </div>

                      <p className="mt-2 line-clamp-2 text-xs font-bold text-slate-900">
                        {offer.productName}
                      </p>

                      <div className="mt-2 flex items-baseline justify-between gap-2">
                        <span className="text-sm font-extrabold tabular-nums text-[#0f766e]">
                          {formatCurrency(offer.price, offer.currency)}
                        </span>
                        <span className="text-[11px] font-semibold text-slate-500">
                          {matrix.offerSpecCounts[idx]} specs
                        </span>
                      </div>
                    </th>
                  ))}
                </tr>
              </thead>

              {compatibility.compatible && (
                <tbody className="divide-y divide-slate-100">
                  {visibleRows.length > 0 ? (
                    visibleRows.map((row) => (
                      <tr
                        key={row.attribute}
                        className={
                          row.hasDifference
                            ? "bg-[#f0fdfa]/55"
                            : "bg-white hover:bg-slate-50/60"
                        }
                      >
                        <td className="px-4 py-3 font-bold text-slate-700">
                          <div className="flex items-center justify-between gap-2">
                            <span>{row.attribute}</span>
                            {row.hasDifference && (
                              <span className="rounded-full bg-[#14b8a6]/15 px-2 py-0.5 text-[10px] font-bold text-[#0f766e]">
                                Differs
                              </span>
                            )}
                          </div>
                        </td>

                        {row.values.map((val, colIdx) => (
                          <td
                            key={`${row.attribute}-${colIdx}`}
                            className="border-l border-slate-100 px-4 py-3 text-slate-800"
                          >
                            {val ? (
                              <span
                                className={
                                  row.hasDifference
                                    ? "font-bold text-slate-900"
                                    : "font-medium text-slate-700"
                                }
                              >
                                {val}
                              </span>
                            ) : (
                              <span className="inline-flex rounded-md border border-amber-200/80 bg-amber-50/70 px-2 py-0.5 text-[10px] font-semibold text-amber-700">
                                Missing
                              </span>
                            )}
                          </td>
                        ))}
                      </tr>
                    ))
                  ) : (
                    <tr>
                      <td
                        colSpan={offers.length + 1}
                        className="px-4 py-10 text-center text-xs font-semibold text-slate-500"
                      >
                        No attributes match this filter. Switch to All Specs to inspect full details.
                      </td>
                    </tr>
                  )}
                </tbody>
              )}
            </table>
          </div>
        </div>
      </div>
    </div>
  );
}
