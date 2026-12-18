export const AVAILABILITY_RANK = {
  IN_STOCK: 0,
  LIMITED_STOCK: 1,
  UNKNOWN: 2,
  OUT_OF_STOCK: 3,
};

export function sortOfferList(offers, sortBy) {
  const list = [...(offers || [])];
  if (sortBy === "PRICE_HIGH_TO_LOW") {
    return list.sort((a, b) => (b.price ?? -1) - (a.price ?? -1));
  }
  if (sortBy === "MATCH_SCORE") {
    return list.sort((a, b) => {
      const scoreDiff = (b._matchExplanation?.matchScore ?? -1) - (a._matchExplanation?.matchScore ?? -1);
      if (scoreDiff !== 0) return scoreDiff;
      return (a.price ?? Number.MAX_SAFE_INTEGER) - (b.price ?? Number.MAX_SAFE_INTEGER);
    });
  }
  if (sortBy === "AVAILABILITY") {
    return list.sort((a, b) => {
      const rankA = AVAILABILITY_RANK[a.availability] ?? 2;
      const rankB = AVAILABILITY_RANK[b.availability] ?? 2;
      if (rankA !== rankB) return rankA - rankB;
      return (a.price ?? Number.MAX_SAFE_INTEGER) - (b.price ?? Number.MAX_SAFE_INTEGER);
    });
  }
  return list.sort(
    (a, b) => (a.price ?? Number.MAX_SAFE_INTEGER) - (b.price ?? Number.MAX_SAFE_INTEGER)
  );
}

export function extractSellerAndMarketplace(offer, explanation) {
  const marketplace =
    explanation?.marketplace ||
    offer?.sourceProvider ||
    "UNKNOWN";

  let seller =
    explanation?.sellerName ||
    offer?.specifications?.Seller ||
    offer?.specifications?.seller ||
    offer?.retailer ||
    "UNKNOWN";

  if (typeof seller === "string") {
    seller = seller.trim();
    if (marketplace && marketplace !== "UNKNOWN" && seller.startsWith(`${marketplace} - `)) {
      seller = seller.slice(marketplace.length + 3).trim();
    }
    if (!seller || seller.toLowerCase() === marketplace.toLowerCase()) {
      seller = "UNKNOWN";
    }
  } else {
    seller = "UNKNOWN";
  }

  return { seller, marketplace };
}

export function extractPackageAndUnitPrice(offer) {
  if (!offer) return { packageLabel: null, unitPrice: null, unitLabel: null };

  const specs = offer.specifications || {};
  const qtySpec = specs["Pack Size"] || specs["Quantity"] || specs["packSize"] || specs["quantity"] || null;
  const text = `${offer.productName || ""} ${qtySpec || ""}`;

  const sheetsMatch = text.match(/(\d{2,5})\s*(sheets?|pcs|pieces?)\b/i);
  const packMatch = text.match(/(?:pack\s+of\s+(\d+)|(\d+)\s*(reams?|packs?|boxes?|cartons?|bundles?))\b/i);

  let packageLabel = qtySpec || null;
  if (!packageLabel && sheetsMatch) {
    packageLabel = `${sheetsMatch[1]} ${sheetsMatch[2].toLowerCase()}`;
  } else if (!packageLabel && packMatch) {
    packageLabel = packMatch[0];
  }

  let unitPrice = null;
  let unitLabel = null;
  if (offer.price != null && offer.price > 0 && sheetsMatch) {
    const count = Number(sheetsMatch[1]);
    if (count > 0) {
      unitPrice = offer.price / count;
      unitLabel = sheetsMatch[2].toLowerCase().startsWith("sheet") ? "sheet" : "pc";
    }
  }

  return { packageLabel, unitPrice, unitLabel };
}

export function canShowVerifiedSavings(summary) {
  if (!summary?.singleVendorOption || !summary?.multiVendorPlan) {
    return false;
  }
  const single = summary.singleVendorOption;
  const multi = summary.multiVendorPlan;
  return (
    single.costVerified === true &&
    multi.costVerified === true &&
    multi.totalAllocatedQuantity === summary.requestedQuantity &&
    single.totalCost != null &&
    multi.totalCost != null &&
    multi.totalCost < single.totalCost
  );
}
