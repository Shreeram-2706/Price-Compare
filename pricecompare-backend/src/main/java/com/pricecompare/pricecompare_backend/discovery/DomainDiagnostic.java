package com.pricecompare.pricecompare_backend.discovery;

/**
 * Structured per-domain execution and failure diagnostic record.
 */
public record DomainDiagnostic(
        String domain,
        String adapterName,
        String requestedUrl,
        Integer httpStatus,
        int discoveredPageCount,
        int extractedOfferCount,
        DiscoveryDiagnosticStatus status,
        String rejectionReason,
        long durationMs
) {
}
