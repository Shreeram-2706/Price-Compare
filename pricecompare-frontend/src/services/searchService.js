const API_BASE_URL = import.meta.env.VITE_API_BASE_URL || "http://localhost:8080";

export async function searchProducts(query, sortBy, options = {}) {
  const backendSort =
    sortBy === "PRICE_HIGH_TO_LOW" ? "PRICE_HIGH_TO_LOW" : "PRICE_LOW_TO_HIGH";
  const response = await fetch(`${API_BASE_URL}/api/v1/search`, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
    },
    body: JSON.stringify({
      query,
      sortBy: backendSort,
      bulkOrder: true,
      orderQuantity: options.orderQuantity || 1,
      deliveryLocation: options.deliveryLocation || null,
      expectedDeliveryDate: options.expectedDeliveryDate || null,
      requiredSpecs: options.requiredSpecs || {},
    }),
    signal: AbortSignal.timeout(310000),
  });

  const data = await response.json().catch(() => null);

  if (!response.ok) {
    throw new Error(
      data?.message || data?.error || `Search failed (${response.status})`
    );
  }

  return data;
}

export async function analyzeSearchQuery(query) {
  const response = await fetch(`${API_BASE_URL}/api/v1/assistant/analyze-query`, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
    },
    body: JSON.stringify({ query }),
    signal: AbortSignal.timeout(15000),
  });

  const data = await response.json().catch(() => null);

  if (!response.ok) {
    throw new Error(
      data?.message || data?.error || `Query analysis failed (${response.status})`
    );
  }

  return data;
}

export async function sendAssistantMessage({
  currentQuery,
  history,
  message,
  resolvedCategory,
  targetSpecKeys,
  knownSpecs,
}) {
  const response = await fetch(`${API_BASE_URL}/api/v1/assistant/chat`, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
    },
    body: JSON.stringify({
      currentQuery: currentQuery || "",
      history: history || [],
      message,
      resolvedCategory: resolvedCategory || null,
      targetSpecKeys: targetSpecKeys || [],
      knownSpecs: knownSpecs || {},
    }),
    signal: AbortSignal.timeout(20000),
  });

  const data = await response.json().catch(() => null);

  if (!response.ok) {
    throw new Error(
      data?.message || data?.error || `Assistant request failed (${response.status})`
    );
  }

  return data;
}

export async function compareOffersWithAi({
  query,
  resolvedCategory,
  userRequirements,
  offers,
}) {
  const response = await fetch(`${API_BASE_URL}/api/v1/assistant/compare`, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
    },
    body: JSON.stringify({
      query: query || "",
      resolvedCategory: resolvedCategory || null,
      userRequirements: userRequirements || null,
      offers: (offers || []).map((o) => ({
        productName: o.productName || "",
        retailer: o.retailer || "",
        price: o.price ?? null,
        currency: o.currency || "INR",
        availability: o.availability || "UNKNOWN",
        stockNote: o.stockNote || null,
        deliveryInfo: o.deliveryInfo || null,
        minimumOrderQty: o.minimumOrderQty ?? 1,
        specifications: o.specifications || {},
      })),
    }),
    signal: AbortSignal.timeout(25000),
  });

  const data = await response.json().catch(() => null);

  if (!response.ok) {
    throw new Error(
      data?.message || data?.error || `Comparison failed (${response.status})`
    );
  }

  return data;
}
