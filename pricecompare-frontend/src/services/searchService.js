const API_BASE_URL = import.meta.env.VITE_API_BASE_URL || "http://localhost:8080";

export async function searchProducts(query, sortBy) {
  const response = await fetch(`${API_BASE_URL}/api/v1/search`, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
    },
    body: JSON.stringify({
      query,
      sortBy,
      bulkOrder: true,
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
