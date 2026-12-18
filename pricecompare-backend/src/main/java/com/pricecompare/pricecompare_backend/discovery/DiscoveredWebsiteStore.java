package com.pricecompare.pricecompare_backend.discovery;

import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * In-memory registry/store of websites discovered during Phase 2 discovery runs.
 * Tracks discovered domains, listing URLs, and discovery success/failure metrics for reuse.
 */
@Component
public class DiscoveredWebsiteStore {

    public record DiscoveredWebsiteRecord(
            String domain,
            Set<String> listingUrls,
            int successCount,
            int failureCount,
            String lastError,
            Instant lastDiscoveredAt
    ) {}

    private final Map<String, DiscoveredWebsiteRecord> store = new ConcurrentHashMap<>();
    private final List<DomainDiagnostic> diagnostics = new CopyOnWriteArrayList<>();

    public void recordDiagnostic(DomainDiagnostic diagnostic) {
        if (diagnostic == null) return;
        diagnostics.add(diagnostic);
        if (diagnostics.size() > 500) {
            diagnostics.remove(0);
        }
    }

    public List<DomainDiagnostic> getDiagnostics() {
        return List.copyOf(diagnostics);
    }

    public void clearDiagnostics() {
        diagnostics.clear();
    }

    public void recordSuccess(String domain, Collection<String> urls) {
        if (domain == null || domain.isBlank()) {
            return;
        }
        String key = domain.trim().toLowerCase();
        store.compute(key, (k, existing) -> {
            Set<String> mergedUrls = existing == null
                    ? new LinkedHashSet<>()
                    : new LinkedHashSet<>(existing.listingUrls());
            if (urls != null) {
                for (String u : urls) {
                    if (u != null && !u.isBlank() && mergedUrls.size() < 50) {
                        mergedUrls.add(u);
                    }
                }
            }
            return new DiscoveredWebsiteRecord(
                    key,
                    Collections.unmodifiableSet(mergedUrls),
                    (existing == null ? 0 : existing.successCount()) + 1,
                    existing == null ? 0 : existing.failureCount(),
                    null,
                    Instant.now()
            );
        });
    }

    public void recordFailure(String domain, String errorMessage) {
        if (domain == null || domain.isBlank()) {
            return;
        }
        String key = domain.trim().toLowerCase();
        store.compute(key, (k, existing) -> new DiscoveredWebsiteRecord(
                key,
                existing == null ? Set.of() : existing.listingUrls(),
                existing == null ? 0 : existing.successCount(),
                (existing == null ? 0 : existing.failureCount()) + 1,
                errorMessage,
                Instant.now()
        ));
    }

    public Map<String, DiscoveredWebsiteRecord> getAll() {
        return Collections.unmodifiableMap(store);
    }

    public DiscoveredWebsiteRecord getByDomain(String domain) {
        return domain == null ? null : store.get(domain.trim().toLowerCase());
    }
}
