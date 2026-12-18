import { useEffect, useRef, useState } from "react";
import { analyzeSearchQuery, searchProducts } from "./services/searchService";
import SpecComparisonModal from "./components/SpecComparisonModal";
import ProcurementAssistant from "./components/ProcurementAssistant";
import ProcurementSummarySection from "./components/ProcurementSummarySection";
import {
  extractPackageAndUnitPrice,
  extractSellerAndMarketplace,
  sortOfferList,
} from "./utils/procurementUiUtils";

const SORT_OPTIONS = [
  { value: "PRICE_LOW_TO_HIGH", label: "Price: Low to High", tag: "LOWEST" },
  { value: "PRICE_HIGH_TO_LOW", label: "Price: High to Low", tag: "HIGHEST" },
  { value: "MATCH_SCORE", label: "Best Match Score", tag: "MATCH" },
  { value: "AVAILABILITY", label: "Availability: In Stock First", tag: "STOCK" },
];

const PLACEHOLDER_EXAMPLES = [
  "Search any product, e.g. Mobile Phones Under 20000",
  "Search any product, e.g. A4 Size Paper",
  "Search any product, e.g. Dell Inspiron 15 Laptop",
  "Search any product, e.g. Milton Sipstar Bottle",
];

function formatPrice(price, currency = "INR") {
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

function getAvailabilityBadge(availability) {
  if (availability === "IN_STOCK") {
    return {
      label: "In Stock",
      dotClass: "bg-[#14b8a6]",
      className: "border-[#99f6e4] bg-[#f0fdfa] text-[#0f766e]",
    };
  }
  if (availability === "OUT_OF_STOCK") {
    return {
      label: "Out of Stock",
      dotClass: "bg-rose-500",
      className: "border-rose-200 bg-rose-50 text-rose-700",
    };
  }
  return {
    label: "Stock Unknown",
    dotClass: "bg-amber-400",
    className: "border-dashed border-slate-300 bg-slate-50 text-slate-600",
  };
}

const VENDOR_DOMAIN_RULES = [
  ["instamart", "swiggy.com"],
  ["swiggy", "swiggy.com"],
  ["amazon", "amazon.in"],
  ["flipkart", "flipkart.com"],
  ["indiamart", "indiamart.com"],
  ["tradeindia", "tradeindia.com"],
  ["exportersindia", "exportersindia.com"],
  ["moglix", "moglix.com"],
  ["industrybuying", "industrybuying.com"],
  ["sufin", "lntsufin.com"],
  ["lntsufin", "lntsufin.com"],
  ["tolexo", "tolexo.com"],
  ["supplyvan", "supplyvan.com"],
  ["shakedeal", "shakedeal.com"],
  ["udaan", "udaan.com"],
  ["power2sme", "power2sme.com"],
  ["gem", "gem.gov.in"],
  ["meesho", "meesho.com"],
  ["zepto", "zeptonow.com"],
  ["blinkit", "blinkit.com"],
  ["jiomart", "jiomart.com"],
  ["reliance digital", "reliancedigital.in"],
  ["reliancedigital", "reliancedigital.in"],
  ["croma", "croma.com"],
  ["vijay sales", "vijaysales.com"],
  ["vijaysales", "vijaysales.com"],
  ["tata cliq", "tatacliq.com"],
  ["tatacliq", "tatacliq.com"],
  ["moglix", "moglix.com"],
  ["industrybuying", "industrybuying.com"],
  ["snapdeal", "snapdeal.com"],
  ["bigbasket", "bigbasket.com"],
  ["nykaa", "nykaa.com"],
  ["myntra", "myntra.com"],
  ["ajio", "ajio.com"],
  ["firstcry", "firstcry.com"],
  ["pepperfry", "pepperfry.com"],
  ["urban ladder", "urbanladder.com"],
  ["lenskart", "lenskart.com"],
  ["boat", "boat-lifestyle.com"],
  ["noise", "gonoise.com"],
  ["apple", "apple.com"],
  ["samsung", "samsung.com"],
  ["vivo", "vivo.com"],
  ["xiaomi", "mi.com"],
  ["oneplus", "oneplus.in"],
  ["realme", "realme.com"],
  ["oppo", "oppo.com"],
  ["dell", "dell.com"],
  ["lenovo", "lenovo.com"],
  ["asus", "asus.com"],
  ["acer", "acer.com"],
  ["milton", "milton.in"],
  ["cello", "celloworld.com"],
  ["91mobiles", "91mobiles.com"],
  ["93mobiles", "93mobiles.com"],
  ["smartprix", "smartprix.com"],
  ["poorvika", "poorvikamobile.com"],
  ["sangeetha", "sangeethamobiles.com"],
  ["sathya", "sathya.store"],
  ["bajaj electronics", "bajajelectronics.com"],
  ["bhatiamobile", "bhatiamobile.com"],
  ["fonezone", "fonezone.com"],
  ["gadgets now", "gadgetsnow.com"],
  ["decathlon", "decathlon.in"],
  ["ikea", "ikea.com"],
  ["cashify", "cashify.in"],
  ["hp store", "hp.com"],
  ["shopclues", "shopclues.com"],
  ["1mg", "1mg.com"],
  ["pharmeasy", "pharmeasy.in"],
  ["apollo pharmacy", "apollopharmacy.in"],
  ["netmeds", "netmeds.com"],
  ["purplle", "purplle.com"],
  ["healthkart", "healthkart.com"],
  ["headphone zone", "headphonezone.in"],
  ["mdcomputers", "mdcomputers.in"],
  ["vedant", "vedantcomputers.com"],
  ["primeabgb", "primeabgb.com"],
  ["elitehubs", "elitehubs.com"],
  ["toolsvilla", "toolsvilla.com"],
];

function resolveVendorDomain(vendorName, productUrl) {
  if (productUrl) {
    try {
      const host = new URL(productUrl).hostname.toLowerCase().replace(/^www\./, "");
      if (
        host &&
        !host.includes("google.") &&
        !host.includes("gstatic.") &&
        !host.includes("googleusercontent.")
      ) {
        return host;
      }
    } catch {
      // Fall through to vendor-name matching
    }
  }

  const normalized = (vendorName || "").trim().toLowerCase();
  if (!normalized) return null;

  for (const [keyword, domain] of VENDOR_DOMAIN_RULES) {
    if (normalized.includes(keyword)) {
      return domain;
    }
  }

  const domainMatch = normalized.match(/([a-z0-9-]+\.(?:co\.in|com|in|net|org|store|io))/);
  if (domainMatch) {
    return domainMatch[1];
  }

  const slug = normalized.replace(/[^a-z0-9]/g, "");
  return slug.length >= 3 ? `${slug}.com` : null;
}

function VendorBadge({ vendor, productUrl }) {
  const [logoFailed, setLogoFailed] = useState(false);
  const label = vendor || "Verified Vendor";
  const domain = resolveVendorDomain(label, productUrl);
  const logoUrl = domain
    ? `https://www.google.com/s2/favicons?domain=${encodeURIComponent(domain)}&sz=64`
    : null;
  const initials = label.trim().charAt(0).toUpperCase() || "V";

  return (
    <span className="inline-flex items-center gap-2 rounded-lg border border-slate-200/90 bg-slate-50 px-2.5 py-1 text-xs font-bold text-slate-800 shadow-[0_1px_2px_rgba(15,23,42,0.03)]">
      <span className="flex h-4 w-4 shrink-0 items-center justify-center overflow-hidden rounded bg-white ring-1 ring-slate-200/70">
        {logoUrl && !logoFailed ? (
          <img
            src={logoUrl}
            alt=""
            className="h-3.5 w-3.5 object-contain"
            loading="lazy"
            onError={() => setLogoFailed(true)}
          />
        ) : (
          <span className="text-[10px] font-extrabold text-[#0f766e]">
            {initials}
          </span>
        )}
      </span>
      <span className="truncate">{label}</span>
    </span>
  );
}

function SearchIcon({ className = "h-5 w-5" }) {
  return (
    <svg
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="2"
      strokeLinecap="round"
      strokeLinejoin="round"
      className={className}
      aria-hidden="true"
    >
      <circle cx="11" cy="11" r="7" />
      <path d="m20 20-3.5-3.5" />
    </svg>
  );
}

function ArrowSendIcon({ className = "h-5 w-5" }) {
  return (
    <svg
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="2.25"
      strokeLinecap="round"
      strokeLinejoin="round"
      className={className}
      aria-hidden="true"
    >
      <path d="M5 12h14" />
      <path d="m13 6 6 6-6 6" />
    </svg>
  );
}

function ExternalArrowIcon({ className = "h-4 w-4" }) {
  return (
    <svg
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="2"
      strokeLinecap="round"
      strokeLinejoin="round"
      className={className}
      aria-hidden="true"
    >
      <path d="M7 17 17 7" />
      <path d="M8 7h9v9" />
    </svg>
  );
}

function ChevronDownIcon({ className = "h-3.5 w-3.5" }) {
  return (
    <svg
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="2"
      strokeLinecap="round"
      strokeLinejoin="round"
      className={className}
      aria-hidden="true"
    >
      <path d="m6 9 6 6 6-6" />
    </svg>
  );
}

function CloseIcon({ className = "h-4 w-4" }) {
  return (
    <svg
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="2"
      strokeLinecap="round"
      strokeLinejoin="round"
      className={className}
      aria-hidden="true"
    >
      <path d="M18 6 6 18" />
      <path d="m6 6 12 12" />
    </svg>
  );
}

function SortFilterIcon({ className = "h-4 w-4" }) {
  return (
    <svg
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="2"
      strokeLinecap="round"
      strokeLinejoin="round"
      className={className}
      aria-hidden="true"
    >
      <path d="M3 6h18" />
      <path d="M7 12h10" />
      <path d="M10 18h4" />
    </svg>
  );
}

function HeroVisualShowcase() {
  return (
    <div className="animate-fade-up-delay-2 relative mx-auto w-full max-w-md lg:max-w-none">
      <div className="relative overflow-hidden rounded-3xl border border-[#ccfbf1] bg-gradient-to-br from-[#f0fdfa] via-white to-[#f8fafc] p-5 shadow-[0_14px_38px_rgba(15,23,42,0.07)]">
        {/* Animated Procurement Vector Illustration */}
        <svg
          viewBox="0 0 420 235"
          fill="none"
          xmlns="http://www.w3.org/2000/svg"
          className="w-full"
          aria-hidden="true"
        >
          {/* Soft ambient backdrop shapes */}
          <circle cx="335" cy="54" r="38" fill="#CCFBF1" opacity="0.7" />
          <circle cx="72" cy="176" r="32" fill="#E0E7FF" opacity="0.65" />

          {/* Connecting animated supply lines from vendor nodes to central desk */}
          <path
            d="M84 62 C 138 62, 148 112, 186 112"
            stroke="#14B8A6"
            strokeWidth="2.5"
            strokeLinecap="round"
            className="animate-dash-flow"
          />
          <path
            d="M84 122 C 132 122, 148 122, 186 122"
            stroke="#6366F1"
            strokeWidth="2.5"
            strokeLinecap="round"
            className="animate-dash-flow"
          />
          <path
            d="M84 182 C 138 182, 148 134, 186 134"
            stroke="#F59E0B"
            strokeWidth="2.5"
            strokeLinecap="round"
            className="animate-dash-flow"
          />

          {/* Left Vendor Nodes */}
          <g className="animate-float-slow">
            <rect x="20" y="42" width="76" height="38" rx="12" fill="#FFFFFF" stroke="#083230" strokeWidth="2" />
            <circle cx="36" cy="61" r="6" fill="#14B8A6" />
            <rect x="48" y="55" width="36" height="5" rx="2.5" fill="#083230" />
            <rect x="48" y="64" width="24" height="4" rx="2" fill="#94A3B8" />
          </g>

          <g className="animate-float-gentle">
            <rect x="20" y="103" width="76" height="38" rx="12" fill="#FFFFFF" stroke="#083230" strokeWidth="2" />
            <circle cx="36" cy="122" r="6" fill="#6366F1" />
            <rect x="48" y="116" width="36" height="5" rx="2.5" fill="#083230" />
            <rect x="48" y="125" width="28" height="4" rx="2" fill="#94A3B8" />
          </g>

          <g className="animate-float-slow">
            <rect x="20" y="163" width="76" height="38" rx="12" fill="#FFFFFF" stroke="#083230" strokeWidth="2" />
            <circle cx="36" cy="182" r="6" fill="#FACC15" />
            <rect x="48" y="176" width="34" height="5" rx="2.5" fill="#083230" />
            <rect x="48" y="185" width="22" height="4" rx="2" fill="#94A3B8" />
          </g>

          {/* Central Procurement Monitor / Comparison Board */}
          <rect x="176" y="46" width="188" height="132" rx="16" fill="#FFFFFF" stroke="#083230" strokeWidth="2.5" />
          <path d="M176 70 H364" stroke="#083230" strokeWidth="2" />
          <circle cx="192" cy="58" r="3.2" fill="#083230" />
          <circle cx="203" cy="58" r="3.2" fill="#14B8A6" />
          <circle cx="214" cy="58" r="3.2" fill="#FACC15" />

          {/* Comparison rows inside monitor */}
          <rect x="190" y="84" width="160" height="24" rx="8" fill="#F0FDFA" stroke="#14B8A6" strokeWidth="1.5" />
          <circle cx="204" cy="96" r="4.5" fill="#14B8A6" />
          <rect x="215" y="93" width="66" height="6" rx="3" fill="#083230" />
          <rect x="304" y="91" width="36" height="10" rx="5" fill="#14B8A6" />

          <rect x="190" y="116" width="160" height="22" rx="8" fill="#F8FAFC" stroke="#E2E8F0" strokeWidth="1.5" />
          <circle cx="204" cy="127" r="4" fill="#94A3B8" />
          <rect x="215" y="124" width="54" height="5.5" rx="2.75" fill="#475569" />
          <rect x="308" y="124" width="32" height="6" rx="3" fill="#CBD5E1" />

          <rect x="190" y="145" width="160" height="22" rx="8" fill="#F8FAFC" stroke="#E2E8F0" strokeWidth="1.5" />
          <circle cx="204" cy="156" r="4" fill="#6366F1" />
          <rect x="215" y="153" width="60" height="5.5" rx="2.75" fill="#475569" />
          <rect x="308" y="153" width="32" height="6" rx="3" fill="#C7D2FE" />

          {/* Floating Procurement Package + Shield Badge */}
          <g className="animate-float-gentle">
            <rect x="336" y="144" width="62" height="56" rx="12" fill="#FACC15" stroke="#083230" strokeWidth="2.5" />
            <path d="M336 162 H398" stroke="#083230" strokeWidth="2" />
            <path d="M367 144 V162" stroke="#083230" strokeWidth="2" />
            <rect x="352" y="172" width="30" height="12" rx="4" fill="#FFFFFF" stroke="#083230" strokeWidth="1.5" />
          </g>

          {/* Verified Check Badge */}
          <g className="animate-float-slow">
            <circle cx="356" cy="48" r="18" fill="#14B8A6" stroke="#083230" strokeWidth="2.5" />
            <path
              d="M348 48 L354 54 L365 42"
              stroke="#FFFFFF"
              strokeWidth="3"
              strokeLinecap="round"
              strokeLinejoin="round"
            />
          </g>

          {/* Small decorative stars / dots */}
          <circle cx="144" cy="40" r="4" fill="#FACC15" />
          <circle cx="156" cy="196" r="3" fill="#14B8A6" />
          <circle cx="394" cy="108" r="3.5" fill="#083230" />
        </svg>

        {/* Crisp Live Quote Preview Strip */}
        <div className="mt-2 rounded-2xl border border-slate-200/90 bg-white p-4 shadow-xs">
          <div className="flex items-center justify-between gap-2 border-b border-slate-100 pb-2.5">
            <span className="truncate text-xs font-extrabold text-slate-900">
              Milton Sipstar 875ml Bottle
            </span>
            <span className="shrink-0 rounded-full bg-[#14b8a6] px-2.5 py-0.5 text-[10px] font-bold text-white">
              Best Quote
            </span>
          </div>

          <div className="mt-2.5 space-y-2 text-xs">
            <div className="flex items-center justify-between">
              <span className="flex items-center gap-2 font-bold text-slate-800">
                <span className="h-2 w-2 rounded-full bg-[#14b8a6]" />
                Milton.in · In Stock
              </span>
              <span className="font-extrabold tabular-nums text-[#0f766e]">
                ₹338.00
              </span>
            </div>
            <div className="flex items-center justify-between">
              <span className="flex items-center gap-2 font-semibold text-slate-600">
                <span className="h-2 w-2 rounded-full bg-[#14b8a6]" />
                Amazon India · In Stock
              </span>
              <span className="font-bold tabular-nums text-slate-700">
                ₹362.00
              </span>
            </div>
            <div className="flex items-center justify-between">
              <span className="flex items-center gap-2 font-semibold text-slate-600">
                <span className="h-2 w-2 rounded-full bg-indigo-500" />
                IndiaMART · Wholesale / B2B
              </span>
              <span className="font-bold tabular-nums text-indigo-700">
                Bulk Quote
              </span>
            </div>
          </div>
        </div>
      </div>
    </div>
  );
}

function SortDropdown({ value, onChange }) {
  const [open, setOpen] = useState(false);
  const containerRef = useRef(null);

  useEffect(() => {
    function handleOutsideClick(event) {
      if (containerRef.current && !containerRef.current.contains(event.target)) {
        setOpen(false);
      }
    }
    function handleEscape(event) {
      if (event.key === "Escape") {
        setOpen(false);
      }
    }
    document.addEventListener("mousedown", handleOutsideClick);
    document.addEventListener("keydown", handleEscape);
    return () => {
      document.removeEventListener("mousedown", handleOutsideClick);
      document.removeEventListener("keydown", handleEscape);
    };
  }, []);

  const activeOption =
    SORT_OPTIONS.find((option) => option.value === value) || SORT_OPTIONS[0];

  return (
    <div ref={containerRef} className="relative inline-block text-left">
      <button
        type="button"
        onClick={() => setOpen((prev) => !prev)}
        aria-haspopup="listbox"
        aria-expanded={open}
        className={`inline-flex items-center gap-2 rounded-full border bg-white px-3 py-1.5 text-[11px] font-semibold text-slate-800 shadow-xs transition-colors ${
          open
            ? "border-[#14b8a6] ring-2 ring-[#14b8a6]/15"
            : "border-slate-200 hover:border-[#14b8a6]"
        }`}
      >
        <SortFilterIcon className="h-3.5 w-3.5 text-[#0d9488]" />
        <span>{activeOption.label}</span>
        <ChevronDownIcon
          className={`h-3 w-3 text-slate-400 transition-transform duration-200 ${
            open ? "rotate-180 text-[#0d9488]" : ""
          }`}
        />
      </button>

      {open && (
        <div
          role="listbox"
          aria-label="Sort vendor prices"
          className="animate-pop-in absolute right-0 z-50 mt-2 w-64 rounded-2xl border border-slate-200/90 bg-white p-2 shadow-[0_16px_40px_rgba(15,23,42,0.14)]"
        >
          <p className="px-3 py-1 text-[10px] font-bold tracking-wider text-slate-400">
            SORT RESULTS
          </p>

          <div className="mt-1 space-y-1">
            {SORT_OPTIONS.map((option) => {
              const selected = option.value === value;
              return (
                <button
                  key={option.value}
                  type="button"
                  role="option"
                  aria-selected={selected}
                  onClick={() => {
                    onChange(option.value);
                    setOpen(false);
                  }}
                  className={`flex w-full items-center justify-between gap-3 rounded-xl px-3 py-2 text-left text-[11px] transition-colors ${
                    selected
                      ? "bg-[#f0fdfa] font-bold text-[#0f766e]"
                      : "font-semibold text-slate-700 hover:bg-slate-50"
                  }`}
                >
                  <span className="flex items-center gap-2.5 truncate">
                    <span
                      className={`h-2 w-2 shrink-0 rounded-full ${
                        selected ? "bg-[#14b8a6]" : "bg-slate-300"
                      }`}
                    />
                    <span className="truncate">{option.label}</span>
                  </span>

                  <span
                    className={`shrink-0 text-[10px] font-bold tracking-wider ${
                      selected ? "text-[#0d9488]" : "text-slate-400"
                    }`}
                  >
                    {option.tag}
                  </span>
                </button>
              );
            })}
          </div>
        </div>
      )}
    </div>
  );
}

function LoadingSkeletons() {
  return (
    <section className="mx-auto mt-10 space-y-4 animate-fade-up">
      <div className="flex items-center justify-between rounded-2xl border border-[#ccfbf1] bg-[#f0fdfa] px-5 py-4">
        <div className="flex items-center gap-3">
          <div className="h-5 w-5 animate-spin rounded-full border-2 border-[#99f6e4] border-t-[#14b8a6]" />
          <div>
            <p className="text-sm font-bold text-[#0f766e]">
              Comparing live vendor prices &amp; stock
            </p>
            <p className="text-xs text-[#115e59]/80">
              Scanning retail, wholesale, and direct store metadata
            </p>
          </div>
        </div>
        <span className="hidden rounded-full bg-white px-3 py-1 text-xs font-semibold text-[#0d9488] sm:inline">
          India · INR
        </span>
      </div>

      {[0, 1, 2].map((item) => (
        <div
          key={item}
          className="flex flex-col gap-4 rounded-2xl border border-slate-200 bg-white p-5 sm:flex-row sm:items-center"
        >
          <div className="h-24 w-24 shrink-0 rounded-xl skeleton-shimmer" />
          <div className="flex-1 space-y-3">
            <div className="flex gap-2">
              <div className="h-6 w-24 rounded-lg skeleton-shimmer" />
              <div className="h-6 w-20 rounded-lg skeleton-shimmer" />
            </div>
            <div className="h-5 w-3/4 rounded-lg skeleton-shimmer" />
            <div className="h-4 w-1/2 rounded-lg skeleton-shimmer" />
          </div>
          <div className="flex items-center justify-between gap-3 sm:w-40 sm:flex-col sm:items-end">
            <div className="h-7 w-28 rounded-lg skeleton-shimmer" />
            <div className="h-10 w-32 rounded-full skeleton-shimmer" />
          </div>
        </div>
      ))}
    </section>
  );
}

function OfferCard({
  offer,
  isBestPrice,
  lowestPrice,
  index,
  isSelectedForCompare,
  onToggleCompare,
  compareLimitReached,
}) {
  const [expanded, setExpanded] = useState(false);
  const [showSpecs, setShowSpecs] = useState(false);
  const [imgFailed, setImgFailed] = useState(false);

  useEffect(() => {
    setImgFailed(false);
  }, [offer.imageUrl]);

  const stock = getAvailabilityBadge(offer.availability);
  const { seller, marketplace } = extractSellerAndMarketplace(offer, offer._matchExplanation);
  const { packageLabel, unitPrice, unitLabel } = extractPackageAndUnitPrice(offer);
  const matchExp = offer._matchExplanation;
  const specs = offer.specifications ? Object.entries(offer.specifications) : [];
  const hasDiscount =
    offer.mrp != null && offer.price != null && offer.mrp > offer.price;
  const discountPercent = hasDiscount
    ? Math.round(((offer.mrp - offer.price) / offer.mrp) * 100)
    : 0;
  const percentHigher =
    !isBestPrice &&
    offer.price != null &&
    lowestPrice != null &&
    lowestPrice > 0 &&
    offer.price > lowestPrice
      ? Math.round(((offer.price - lowestPrice) / lowestPrice) * 100)
      : 0;
  const hasLongDescription = (offer.description?.length || 0) > 150;

  return (
    <article
      style={{ animationDelay: `${Math.min(index, 10) * 45}ms` }}
      className={`animate-card-in group flex flex-col justify-between gap-5 rounded-2xl border bg-white p-5 transition-[transform,border-color,box-shadow] duration-200 hover:-translate-y-0.5 hover:shadow-[0_10px_28px_rgba(15,23,42,0.06)] sm:flex-row sm:items-stretch ${
        isBestPrice
          ? "border-[#14b8a6]/70 bg-gradient-to-r from-[#f0fdfa]/45 via-white to-white ring-1 ring-[#14b8a6]/20"
          : "border-slate-200/90 hover:border-[#5eead4]"
      }`}
    >
      <div className="flex min-w-0 flex-1 items-start gap-4">
        <div className="flex h-24 w-24 shrink-0 items-center justify-center overflow-hidden rounded-xl border border-slate-200/80 bg-white p-2 transition-transform duration-200 group-hover:scale-[1.03]">
          {offer.imageUrl && !imgFailed ? (
            <img
              key={offer.imageUrl}
              src={offer.imageUrl}
              alt={offer.productName}
              referrerPolicy="no-referrer"
              className="h-full w-full object-contain"
              loading="lazy"
              onLoad={(event) => {
                if (
                  event.currentTarget.naturalWidth <= 10 ||
                  event.currentTarget.naturalHeight <= 10
                ) {
                  setImgFailed(true);
                }
              }}
              onError={() => setImgFailed(true)}
            />
          ) : (
            <span className="text-xs font-medium text-slate-400">No image</span>
          )}
        </div>

        <div className="min-w-0 flex-1">
          <div className="flex flex-wrap items-center gap-2">
            <VendorBadge
              vendor={marketplace}
              productUrl={offer.productUrl}
            />

            <span
              className={`rounded-lg border px-2.5 py-1 text-xs font-semibold ${
                seller === "UNKNOWN"
                  ? "border-amber-200 bg-amber-50 text-amber-800"
                  : "border-slate-200 bg-white text-slate-700"
              }`}
            >
              Seller: {seller}
            </span>

            {matchExp && (
              <span
                className={`rounded-lg border px-2.5 py-1 text-xs font-bold tabular-nums ${
                  matchExp.classification === "EXACT_MATCH"
                    ? "border-[#99f6e4] bg-[#f0fdfa] text-[#0f766e]"
                    : "border-slate-200 bg-slate-50 text-slate-700"
                }`}
              >
                {matchExp.classification === "EXACT_MATCH" ? "Exact Match" : "Compatible"} · {Math.round(matchExp.matchScore)}%
              </span>
            )}

            {offer.minimumOrderQty != null && (
              <span className="rounded-lg border border-slate-200 bg-slate-50 px-2.5 py-1 text-xs font-semibold tabular-nums text-slate-700">
                MOQ: {offer.minimumOrderQty} units
              </span>
            )}

            <span
              className={`inline-flex items-center gap-1.5 rounded-lg border px-2.5 py-1 text-xs font-semibold ${stock.className}`}
            >
              <span className={`h-1.5 w-1.5 rounded-full ${stock.dotClass}`} />
              {offer.stockNote ? `${stock.label} · ${offer.stockNote}` : stock.label}
            </span>

            {offer.deliveryInfo && (
              <span className="inline-flex items-center gap-1 rounded-lg border border-slate-200 bg-slate-50 px-2.5 py-1 text-xs font-semibold text-slate-700">
                {offer.deliveryInfo}
              </span>
            )}
          </div>

          <h3 className="mt-2.5 text-[15px] font-bold leading-snug text-slate-900 sm:text-base">
            {offer.productName}
          </h3>

          {matchExp && ((matchExp.matchedSpecs?.length > 0) || (matchExp.missingSpecs?.length > 0) || (matchExp.conflictingSpecs?.length > 0)) && (
            <div className="mt-1.5 flex flex-wrap items-center gap-1.5 text-[11px]">
              {matchExp.matchedSpecs?.length > 0 && (
                <span className="rounded-md bg-[#f0fdfa] px-2 py-0.5 font-semibold text-[#0f766e]">
                  Matched: {matchExp.matchedSpecs.join(", ")}
                </span>
              )}
              {matchExp.missingSpecs?.length > 0 && (
                <span className="rounded-md bg-amber-50 px-2 py-0.5 font-semibold text-amber-800">
                  Missing: {matchExp.missingSpecs.join(", ")}
                </span>
              )}
              {matchExp.conflictingSpecs?.length > 0 && (
                <span className="rounded-md bg-rose-50 px-2 py-0.5 font-semibold text-rose-700">
                  Conflict: {matchExp.conflictingSpecs.join(", ")}
                </span>
              )}
            </div>
          )}

          {offer.description && (
            <p
              className={`mt-1.5 text-[13px] leading-relaxed text-slate-500 ${
                expanded ? "" : "line-clamp-2"
              }`}
            >
              {offer.description}
            </p>
          )}

          {(hasLongDescription || specs.length > 0) && (
            <div className="mt-2.5 flex flex-wrap items-center gap-x-4 gap-y-1.5 text-xs">
              {hasLongDescription && (
                <button
                  type="button"
                  onClick={() => setExpanded((prev) => !prev)}
                  className="inline-flex items-center gap-1 font-bold text-[#0d9488] transition-colors hover:text-[#0f766e]"
                >
                  <span>{expanded ? "Show less" : "More details"}</span>
                  <ChevronDownIcon
                    className={`h-3.5 w-3.5 transition-transform duration-200 ${
                      expanded ? "rotate-180" : ""
                    }`}
                  />
                </button>
              )}

              {specs.length > 0 && (
                <button
                  type="button"
                  onClick={() => setShowSpecs((prev) => !prev)}
                  className="inline-flex items-center gap-1 font-bold text-slate-700 underline decoration-[#5eead4] underline-offset-4 transition-colors hover:text-[#0d9488]"
                >
                  <span>
                    {showSpecs
                      ? "Hide specifications"
                      : `View specifications (${specs.length})`}
                  </span>
                  <ChevronDownIcon
                    className={`h-3.5 w-3.5 transition-transform duration-200 ${
                      showSpecs ? "rotate-180" : ""
                    }`}
                  />
                </button>
              )}

              <button
                type="button"
                onClick={() => onToggleCompare(offer)}
                disabled={!isSelectedForCompare && compareLimitReached}
                className={`inline-flex items-center gap-1 rounded-full border px-2.5 py-0.5 text-[11px] font-bold transition-colors ${
                  isSelectedForCompare
                    ? "border-[#14b8a6] bg-[#f0fdfa] text-[#0f766e]"
                    : "border-slate-200 bg-white text-slate-600 hover:border-[#14b8a6] hover:text-[#0d9488] disabled:cursor-not-allowed disabled:opacity-45"
                }`}
              >
                <span>{isSelectedForCompare ? "✓ In Compare" : "+ Compare"}</span>
              </button>
            </div>
          )}

          {specs.length > 0 && showSpecs && (
            <dl className="mt-3 grid grid-cols-1 gap-x-6 gap-y-2 rounded-xl border border-[#ccfbf1] bg-[#f8fffe] p-3.5 text-xs sm:grid-cols-2 animate-fade-up">
              {specs.map(([key, value]) => (
                <div
                  key={key}
                  className="flex items-baseline justify-between gap-3 border-b border-slate-200/70 pb-1.5 last:border-b-0"
                >
                  <dt className="shrink-0 font-semibold text-slate-500">{key}</dt>
                  <dd className="text-right font-bold text-slate-800">{value}</dd>
                </div>
              ))}
            </dl>
          )}
        </div>
      </div>

      <div className="flex shrink-0 flex-row items-center justify-between gap-4 border-t border-slate-100 pt-3.5 sm:w-48 sm:flex-col sm:items-end sm:justify-between sm:border-t-0 sm:border-l sm:border-slate-100 sm:pt-0 sm:pl-5">
        <div className="text-left sm:text-right">
          {isBestPrice && (
            <span className="mb-1.5 inline-flex items-center gap-1 rounded-full bg-[#14b8a6] px-2.5 py-0.5 text-[11px] font-bold text-white shadow-xs">
              Best Price
            </span>
          )}

          <p className="text-2xl font-extrabold tabular-nums tracking-tight text-slate-900">
            {formatPrice(offer.price, offer.currency)}
          </p>

          {(packageLabel || unitPrice != null) && (
            <p className="mt-0.5 text-[11px] font-semibold tabular-nums text-slate-500">
              {packageLabel ? packageLabel : ""}
              {packageLabel && unitPrice != null ? " · " : ""}
              {unitPrice != null ? `${formatPrice(unitPrice, offer.currency)}/${unitLabel}` : ""}
            </p>
          )}

          {hasDiscount && (
            <div className="mt-0.5 flex flex-wrap items-center gap-1.5 sm:justify-end">
              <span className="text-xs font-medium tabular-nums text-slate-400 line-through">
                {formatPrice(offer.mrp, offer.currency)}
              </span>
              <span className="text-xs font-bold tabular-nums text-[#0d9488]">
                {discountPercent}% off
              </span>
            </div>
          )}
        </div>

        {offer.productUrl ? (
          <a
            href={offer.productUrl}
            target="_blank"
            rel="noopener noreferrer"
            className="group/btn inline-flex items-center justify-center gap-1.5 rounded-full bg-[#14b8a6] px-5 py-2.5 text-sm font-bold text-white shadow-xs transition-[background-color,transform] duration-150 hover:bg-[#0d9488] active:scale-95 focus:outline-none focus:ring-2 focus:ring-[#14b8a6] focus:ring-offset-2 sm:w-full"
          >
            <span>{offer.price == null ? "Get Quote" : "View Deal"}</span>
            <ExternalArrowIcon className="h-4 w-4 transition-transform duration-150 group-hover/btn:translate-x-0.5 group-hover/btn:-translate-y-0.5" />
          </a>
        ) : (
          <span className="rounded-full bg-slate-100 px-4 py-2.5 text-sm font-semibold text-slate-400">
            Link unavailable
          </span>
        )}
      </div>
    </article>
  );
}

export default function App() {
  const [query, setQuery] = useState("");
  const [sortBy, setSortBy] = useState("PRICE_LOW_TO_HIGH");
  const [selectedForCompare, setSelectedForCompare] = useState([]);
  const [showCompareModal, setShowCompareModal] = useState(false);
  const [activeRequirements, setActiveRequirements] = useState(null);
  const [assistantOpen, setAssistantOpen] = useState(false);
  const [requirementAnalysis, setRequirementAnalysis] = useState(null);
  const [analyzingQuery, setAnalyzingQuery] = useState(false);
  const [placeholderIndex, setPlaceholderIndex] = useState(0);
  const [results, setResults] = useState(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState("");

  useEffect(() => {
    if (query) {
      return undefined;
    }
    const timer = setInterval(() => {
      setPlaceholderIndex((prev) => (prev + 1) % PLACEHOLDER_EXAMPLES.length);
    }, 2800);
    return () => clearInterval(timer);
  }, [query]);

  async function runSearch(targetQuery, targetSort = sortBy, options = {}) {
    const trimmedQuery = targetQuery.trim();

    if (!trimmedQuery) {
      setError("Enter a product name or model to compare supplier quotes");
      return;
    }

    setLoading(true);
    setError("");
    setResults(null);
    setSelectedForCompare([]);
    setShowCompareModal(false);

    const hasRequirements =
      (options?.requiredSpecs && Object.keys(options.requiredSpecs).length > 0) ||
      Boolean(options?.orderQuantity && options.orderQuantity > 1) ||
      Boolean(options?.deliveryLocation) ||
      Boolean(options?.expectedDeliveryDate);
    setActiveRequirements(
      hasRequirements
        ? {
            requiredSpecs: options.requiredSpecs || {},
            orderQuantity: options.orderQuantity || null,
            deliveryLocation: options.deliveryLocation || null,
            expectedDeliveryDate: options.expectedDeliveryDate || null,
          }
        : null
    );

    try {
      const data = await searchProducts(trimmedQuery, targetSort, options);
      setResults(data);
    } catch (err) {
      setError(
        err.name === "TimeoutError"
          ? "Search timed out. Try again"
          : err.message || "Unable to complete search"
      );
    } finally {
      setLoading(false);
    }
  }

  async function handleSearch(event) {
    event.preventDefault();
    const trimmedQuery = query.trim();
    if (!trimmedQuery) {
      setError("Enter a product name or model to compare supplier quotes");
      return;
    }

    setError("");
    setResults(null);
    setSelectedForCompare([]);
    setShowCompareModal(false);
    setAnalyzingQuery(true);
    try {
      const analysis = await analyzeSearchQuery(trimmedQuery);
      if (analysis?.needsClarification) {
        setRequirementAnalysis(analysis);
        setAssistantOpen(true);
        return;
      }
      setRequirementAnalysis(null);
      await runSearch(trimmedQuery, sortBy, {
        requiredSpecs: analysis?.detectedSpecs || {},
      });
    } catch {
      setRequirementAnalysis(null);
      await runSearch(trimmedQuery, sortBy);
    } finally {
      setAnalyzingQuery(false);
    }
  }

  function getOfferKey(offer) {
    return offer.offerId != null
      ? `id:${offer.offerId}`
      : `${offer.retailer}|${offer.productUrl}|${offer.productName}`;
  }

  function handleToggleCompare(offer) {
    const key = getOfferKey(offer);
    setSelectedForCompare((prev) => {
      const exists = prev.some((item) => getOfferKey(item) === key);
      if (exists) {
        return prev.filter((item) => getOfferKey(item) !== key);
      }
      if (prev.length >= 4) {
        return prev;
      }
      return [...prev, offer];
    });
  }

  const explanations = results?.procurementSummary?.topMatchExplanations || [];
  const findExplanation = (offer) =>
    explanations.find(
      (exp) =>
        (offer.offerId != null && exp.offerId === offer.offerId) ||
        (exp.productName && offer.productName && exp.productName === offer.productName)
    ) || null;

  const rawOffers = results?.comparisons
    ? results.comparisons.flatMap((group) =>
        (group.offers || []).map((offer) => {
          const enriched = {
            ...offer,
            imageUrl: offer.imageUrl || group.imageUrl,
            productName: offer.productName || group.productName,
          };
          return { ...enriched, _matchExplanation: findExplanation(enriched) };
        })
      )
    : [];

  const rawSimilarOffers = results?.similarComparisons
    ? results.similarComparisons.flatMap((group) =>
        (group.offers || []).map((offer) => {
          const enriched = {
            ...offer,
            imageUrl: offer.imageUrl || group.imageUrl,
            productName: offer.productName || group.productName,
          };
          return { ...enriched, _matchExplanation: findExplanation(enriched) };
        })
      )
    : [];

  const similarOffers = sortOfferList(rawSimilarOffers, sortBy);

  const allOffers = sortOfferList(rawOffers, sortBy);

  const validPrices = allOffers
    .map((o) => o.price)
    .filter((p) => p != null && p > 0);
  const lowestPrice = validPrices.length > 0 ? Math.min(...validPrices) : null;
  const highestPrice = validPrices.length > 0 ? Math.max(...validPrices) : null;
  const uniqueVendors = new Set(
    allOffers.map((o) => (o.retailer || "").trim().toLowerCase()).filter(Boolean)
  ).size;
  const defaultCurrency = allOffers[0]?.currency || "INR";

  const isPreSearchAssistant = Boolean(requirementAnalysis && assistantOpen && !results && !loading);
  const isIdle = !results && !loading && !error && !isPreSearchAssistant;

  return (
    <div className="flex min-h-screen flex-col bg-gradient-to-b from-[#f0fdfa]/65 via-white to-white text-slate-900">
      <header className="border-b border-slate-200/70 bg-white/90 backdrop-blur-xs">
        <div className="mx-auto flex h-16 max-w-6xl items-center justify-between px-6">
          <div className="group flex items-center gap-2.5 animate-fade-up">
            <span className="flex h-8 w-8 items-center justify-center rounded-xl bg-[#14b8a6] text-white shadow-xs transition-transform duration-200 group-hover:scale-105">
              <SearchIcon className="h-4 w-4" />
            </span>
            <span className="text-xl font-extrabold tracking-tight text-slate-900">
              Price<span className="text-[#14b8a6]">Compare</span>
            </span>
          </div>

          {isPreSearchAssistant && (
            <button
              type="button"
              onClick={() => {
                setAssistantOpen(false);
                setRequirementAnalysis(null);
              }}
              className="rounded-full border border-slate-200 bg-white px-4 py-1.5 text-xs font-semibold text-slate-700 transition-colors hover:border-[#14b8a6] hover:text-[#0f766e]"
            >
              ← New Search
            </button>
          )}
        </div>
      </header>

      <main
        className={`mx-auto w-full max-w-6xl flex-1 px-6 ${
          isIdle ? "flex flex-col justify-center py-10" : "py-7"
        }`}
      >
        {!isPreSearchAssistant && (
        <section
          className={
            isIdle
              ? "grid items-center gap-10 lg:grid-cols-12"
              : "mx-auto w-full max-w-3xl text-center"
          }
        >
          <div className={isIdle ? "text-center lg:col-span-7 lg:text-left" : ""}>
            {isIdle ? (
              <>
                <h1 className="animate-fade-up text-4xl font-extrabold tracking-tight text-slate-900 sm:text-5xl">
                  Compare prices across{" "}
                  <span className="relative inline-block text-[#14b8a6]">
                    Indian vendors
                    <span className="animate-underline absolute right-0 -bottom-1 left-0 h-1 rounded-full bg-[#14b8a6]/35" />
                  </span>
                </h1>

                <p className="animate-fade-up-delay-1 mt-4 text-base font-medium text-slate-500">
                  Search any product to compare retail and wholesale quotes, live stock availability, and specifications
                </p>
              </>
            ) : (
              <h1 className="text-2xl font-extrabold tracking-tight text-slate-900 sm:text-3xl">
                Compare prices across{" "}
                <span className="text-[#14b8a6]">Indian vendors</span>
              </h1>
            )}

            <form
              onSubmit={handleSearch}
              className={isIdle ? "animate-fade-up-delay-2 mt-8" : "mt-5"}
            >
              <div className="flex items-center gap-2 rounded-full border-2 border-slate-200 bg-white p-1.5 pl-5 shadow-[0_6px_24px_rgba(15,23,42,0.06)] transition-[border-color,box-shadow,transform] duration-200 hover:border-slate-300 focus-within:scale-[1.01] focus-within:border-[#14b8a6] focus-within:shadow-[0_10px_30px_rgba(20,184,166,0.18)]">
                <SearchIcon className="h-5 w-5 shrink-0 text-slate-400" />

                <input
                  type="text"
                  value={query}
                  onChange={(event) => setQuery(event.target.value)}
                  placeholder={PLACEHOLDER_EXAMPLES[placeholderIndex]}
                  maxLength={200}
                  aria-label="Search product"
                  className="min-w-0 flex-1 bg-transparent py-2.5 text-sm font-semibold text-slate-900 placeholder:font-medium placeholder:text-slate-400 focus:outline-none"
                />

                {query && !loading && (
                  <button
                    type="button"
                    onClick={() => setQuery("")}
                    aria-label="Clear search"
                    className="rounded-full p-1.5 text-slate-400 transition-[background-color,color,transform] duration-150 hover:bg-slate-100 hover:text-slate-700 active:scale-90"
                  >
                    <CloseIcon className="h-4 w-4" />
                  </button>
                )}

                <button
                  type="submit"
                  disabled={loading || analyzingQuery}
                  aria-label="Search products"
                  title="Search"
                  className="group/send flex h-11 w-11 shrink-0 items-center justify-center rounded-full bg-[#14b8a6] text-white shadow-xs transition-[background-color,transform,box-shadow] duration-150 hover:bg-[#0d9488] hover:shadow-[0_4px_14px_rgba(20,184,166,0.35)] active:scale-90 focus:outline-none focus:ring-2 focus:ring-[#14b8a6] focus:ring-offset-2 disabled:cursor-not-allowed disabled:opacity-60"
                >
                  {loading || analyzingQuery ? (
                    <span className="h-4 w-4 animate-spin rounded-full border-2 border-white/40 border-t-white" />
                  ) : (
                    <ArrowSendIcon className="h-5 w-5 transition-transform duration-150 group-hover/send:translate-x-0.5" />
                  )}
                </button>
              </div>
            </form>
          </div>

          {isIdle && (
            <div className="lg:col-span-5">
              <HeroVisualShowcase />
            </div>
          )}
        </section>
        )}

        {loading && <LoadingSkeletons />}

        {error && (
          <div className="mx-auto mt-8 max-w-3xl rounded-2xl border border-rose-200 bg-rose-50 px-5 py-4 text-sm font-semibold text-rose-700 animate-fade-up">
            {error}
          </div>
        )}

        {results && !loading && (
          <section className="mt-7">
            <div className="relative z-30 mb-5 flex flex-wrap items-center justify-between gap-4 rounded-2xl border border-slate-200/90 bg-white px-5 py-4 shadow-[0_4px_16px_rgba(15,23,42,0.04)]">
              <div>
                <h2 className="text-xl font-extrabold tracking-tight text-slate-900">
                  {results.query}
                </h2>
                <p className="mt-0.5 text-xs font-semibold tabular-nums text-slate-500">
                  {allOffers.length} offer
                  {allOffers.length === 1 ? "" : "s"} across {uniqueVendors} supplier
                  {uniqueVendors === 1 ? "" : "s"}
                </p>

                {(results.minPriceFilter != null || results.maxPriceFilter != null) && (
                  <div className="mt-2 flex flex-wrap items-center gap-1.5">
                    <span className="rounded-md border border-indigo-200 bg-indigo-50 px-2 py-0.5 text-[11px] font-bold tabular-nums text-indigo-700">
                      {results.minPriceFilter != null && results.maxPriceFilter != null
                        ? `Budget: ${formatPrice(results.minPriceFilter, defaultCurrency)} – ${formatPrice(results.maxPriceFilter, defaultCurrency)}`
                        : results.maxPriceFilter != null
                          ? `Under ${formatPrice(results.maxPriceFilter, defaultCurrency)}`
                          : `Above ${formatPrice(results.minPriceFilter, defaultCurrency)}`}
                    </span>
                  </div>
                )}
              </div>

              <div className="flex flex-wrap items-center gap-3">
                {lowestPrice != null && (
                  <>
                    <div className="rounded-xl border border-[#99f6e4] bg-[#f0fdfa] px-4 py-2">
                      <p className="text-[11px] font-bold text-[#0f766e]">
                        Lowest Price
                      </p>
                      <p className="text-base font-extrabold tabular-nums text-[#115e59]">
                        {formatPrice(lowestPrice, defaultCurrency)}
                      </p>
                    </div>

                    <div className="rounded-xl border border-slate-200 bg-slate-50 px-4 py-2">
                      <p className="text-[11px] font-bold text-slate-500">
                        Highest Price
                      </p>
                      <p className="text-base font-extrabold tabular-nums text-slate-800">
                        {formatPrice(highestPrice, defaultCurrency)}
                      </p>
                    </div>
                  </>
                )}

                {(rawOffers.length > 0 || rawSimilarOffers.length > 0) && (
                  <div className="flex flex-wrap items-center gap-2 border-l border-slate-200/80 pl-3">
                    <button
                      type="button"
                      onClick={() => setAssistantOpen(true)}
                      className="inline-flex items-center gap-1.5 rounded-full border border-[#99f6e4] bg-[#f0fdfa] px-3 py-1.5 text-[11px] font-bold text-[#0f766e] shadow-xs transition-colors hover:border-[#14b8a6] hover:bg-[#ccfbf1]/50"
                    >
                      <span>Refine Specs</span>
                    </button>

                    <span className="hidden text-[11px] font-semibold text-slate-500 sm:inline">
                      Sort by
                    </span>
                    <SortDropdown value={sortBy} onChange={setSortBy} />
                  </div>
                )}
              </div>
            </div>

            <ProcurementSummarySection
              summary={results?.procurementSummary}
              formatPrice={formatPrice}
            />

            {allOffers.length > 0 ? (
              <div className="relative z-10 space-y-3.5">
                {allOffers.map((offer, index) => (
                  <OfferCard
                    key={offer.offerId ?? `${offer.retailer}-${index}`}
                    offer={offer}
                    index={index}
                    lowestPrice={lowestPrice}
                    isBestPrice={
                      lowestPrice != null && offer.price === lowestPrice
                    }
                    isSelectedForCompare={selectedForCompare.some(
                      (item) => getOfferKey(item) === getOfferKey(offer)
                    )}
                    onToggleCompare={handleToggleCompare}
                    compareLimitReached={selectedForCompare.length >= 4}
                  />
                ))}
              </div>
            ) : (
              <div className="rounded-2xl border border-dashed border-slate-300 bg-white p-8 text-center">
                <h3 className="text-sm font-bold text-slate-800">
                  {similarOffers.length > 0
                    ? "No exact matches for all selected specifications"
                    : "No matching vendor offers found"}
                </h3>
                <p className="mx-auto mt-2 max-w-2xl text-xs font-medium leading-relaxed text-slate-600">
                  {similarOffers.length > 0
                    ? results?.missingRequirementExplanation ||
                      "Partial matches and similar alternatives are displayed below for comparison"
                    : "Check the product name or model code and search again"}
                </p>
              </div>
            )}

            {similarOffers.length > 0 && (
              <div className="mt-10">
                <div className="mb-4 flex items-center justify-between border-b border-slate-200 pb-3">
                  <div>
                    <h3 className="text-base font-extrabold tracking-tight text-slate-900">
                      Compatible Alternatives to Compare
                    </h3>
                    <p className="text-xs font-medium text-slate-500">
                      {similarOffers.length} compatible alternative{similarOffers.length === 1 ? "" : "s"} with partial or unverified specs
                    </p>
                  </div>
                </div>

                <div className="space-y-3.5">
                  {similarOffers.map((offer, index) => (
                    <OfferCard
                      key={offer.offerId ?? `sim-${offer.retailer}-${index}`}
                      offer={offer}
                      index={index}
                      lowestPrice={lowestPrice}
                      isBestPrice={false}
                      isSelectedForCompare={selectedForCompare.some(
                        (item) => getOfferKey(item) === getOfferKey(offer)
                      )}
                      onToggleCompare={handleToggleCompare}
                      compareLimitReached={selectedForCompare.length >= 4}
                    />
                  ))}
                </div>
              </div>
            )}
          </section>
        )}
        {selectedForCompare.length > 0 && (
          <div className="animate-pop-in fixed right-6 bottom-6 z-40 flex flex-wrap items-center gap-3 rounded-2xl border border-[#99f6e4] bg-white px-4 py-3 shadow-[0_14px_40px_rgba(15,23,42,0.16)]">
            <span className="text-xs font-bold text-slate-700">
              {selectedForCompare.length} of 4 selected for spec comparison
            </span>

            <button
              type="button"
              disabled={selectedForCompare.length < 2}
              onClick={() => setShowCompareModal(true)}
              className="rounded-full bg-[#14b8a6] px-4 py-1.5 text-xs font-bold text-white transition-colors hover:bg-[#0d9488] disabled:cursor-not-allowed disabled:opacity-45"
            >
              Compare Specs ({selectedForCompare.length})
            </button>

            <button
              type="button"
              onClick={() => {
                setSelectedForCompare([]);
                setShowCompareModal(false);
              }}
              className="rounded-full border border-slate-200 px-3 py-1.5 text-xs font-semibold text-slate-600 hover:bg-slate-50"
            >
              Clear
            </button>
          </div>
        )}

        {showCompareModal && selectedForCompare.length >= 2 && (
          <SpecComparisonModal
            offers={selectedForCompare}
            query={results?.query || query}
            resolvedCategory={results?.resolvedCategory || null}
            targetSpecKeys={results?.targetSpecKeys || []}
            userRequirements={{
              ...(activeRequirements || {}),
              minPrice: results?.minPriceFilter ?? null,
              maxPrice: results?.maxPriceFilter ?? null,
            }}
            onRemoveOffer={(offerToRemove) => {
              const next = selectedForCompare.filter(
                (item) => getOfferKey(item) !== getOfferKey(offerToRemove)
              );
              setSelectedForCompare(next);
              if (next.length < 2) {
                setShowCompareModal(false);
              }
            }}
            onClose={() => setShowCompareModal(false)}
          />
        )}

        {((results && !loading) || assistantOpen) && (
          <ProcurementAssistant
            open={assistantOpen}
            onOpenChange={(nextOpen) => {
              setAssistantOpen(nextOpen);
              if (!nextOpen) {
                setRequirementAnalysis(null);
              }
            }}
            currentQuery={results?.query || query}
            resolvedCategory={results?.resolvedCategory || requirementAnalysis?.category || null}
            targetSpecKeys={results?.targetSpecKeys || requirementAnalysis?.targetSpecKeys || []}
            initialAnalysis={requirementAnalysis}
            fullPageMode={isPreSearchAssistant}
            showFloatingButton={false}
            hasCompareBar={selectedForCompare.length > 0}
            onApplyRefinedSearch={({
              refinedQuery,
              requiredSpecs,
              orderQuantity,
              deliveryLocation,
              expectedDeliveryDate,
            }) => {
              setQuery(refinedQuery);
              setAssistantOpen(false);
              setRequirementAnalysis(null);
              runSearch(refinedQuery, sortBy, {
                orderQuantity,
                deliveryLocation,
                expectedDeliveryDate,
                requiredSpecs,
              });
            }}
          />
        )}
      </main>

      <footer className="border-t border-slate-100 bg-white py-5 text-center text-xs font-medium text-slate-400">
        Prices and stock availability reflect latest vendor checks. Verify the final quote on the vendor page before ordering.
      </footer>
    </div>
  );
}
