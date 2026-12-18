package com.pricecompare.pricecompare_backend.discovery;

public enum DiscoveryDiagnosticStatus {
    DISCOVERED,
    ROBOTS_DISALLOWED,
    HTTP_BLOCKED,
    HTTP_ERROR,
    EMPTY_PAGE,
    JAVASCRIPT_REQUIRED,
    EXTRACTION_FAILED,
    IRRELEVANT_RESULTS,
    SUCCESS
}
