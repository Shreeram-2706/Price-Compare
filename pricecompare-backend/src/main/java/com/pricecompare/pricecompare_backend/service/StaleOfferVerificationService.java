package com.pricecompare.pricecompare_backend.service;

import com.pricecompare.pricecompare_backend.entity.PriceSnapshot;
import com.pricecompare.pricecompare_backend.entity.ProductOffer;
import com.pricecompare.pricecompare_backend.enums.OfferAvailability;
import com.pricecompare.pricecompare_backend.integration.provider.ProviderUrlUtils;
import com.pricecompare.pricecompare_backend.repository.PriceSnapshotRepository;
import com.pricecompare.pricecompare_backend.repository.ProductOfferRepository;
import com.pricecompare.pricecompare_backend.service.DirectPageEnrichmentService.ScrapedOfferSnapshot;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import reactor.core.publisher.Flux;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Periodically rechecks stale persisted offers against their direct vendor URLs
 * to keep stock availability, explicit stock counts, prices, and lastVerifiedAt current.
 */
@Service
public class StaleOfferVerificationService {

    private static final Logger log = LoggerFactory.getLogger(StaleOfferVerificationService.class);
    private static final Duration BATCH_TIMEOUT = Duration.ofSeconds(20);

    private final ProductOfferRepository offerRepository;
    private final PriceSnapshotRepository snapshotRepository;
    private final DirectPageEnrichmentService enrichmentService;
    private final TransactionTemplate transactionTemplate;
    private final boolean enabled;
    private final long staleAfterHours;
    private final int batchSize;

    public StaleOfferVerificationService(
            ProductOfferRepository offerRepository,
            PriceSnapshotRepository snapshotRepository,
            DirectPageEnrichmentService enrichmentService,
            TransactionTemplate transactionTemplate,
            @Value("${pricecompare.verification.stale-recheck.enabled:true}") boolean enabled,
            @Value("${pricecompare.verification.stale-recheck.stale-after-hours:6}") long staleAfterHours,
            @Value("${pricecompare.verification.stale-recheck.batch-size:20}") int batchSize
    ) {
        this.offerRepository = offerRepository;
        this.snapshotRepository = snapshotRepository;
        this.enrichmentService = enrichmentService;
        this.transactionTemplate = transactionTemplate;
        this.enabled = enabled;
        this.staleAfterHours = Math.max(1, staleAfterHours);
        this.batchSize = Math.max(1, Math.min(50, batchSize));
    }

    @Scheduled(
            fixedDelayString = "${pricecompare.verification.stale-recheck.fixed-delay-ms:900000}",
            initialDelay = 60000
    )
    public void recheckStaleOffers() {
        if (!enabled) {
            return;
        }

        Instant cutoff = Instant.now().minus(Duration.ofHours(staleAfterHours));
        List<ProductOffer> staleOffers = offerRepository
                .findByLastVerifiedAtIsNullOrLastVerifiedAtBeforeOrderByLastVerifiedAtAsc(
                        cutoff,
                        PageRequest.of(0, batchSize)
                );

        List<ProductOffer> eligible = staleOffers.stream()
                .filter(offer -> ProviderUrlUtils.isDirectVendorUrl(offer.getProductUrl()))
                .toList();

        if (eligible.isEmpty()) {
            return;
        }

        AtomicInteger updatedCount = new AtomicInteger(0);

        Flux.fromIterable(eligible)
                .flatMap(offer -> enrichmentService.inspectDirectPage(offer.getProductUrl())
                        .doOnNext(snapshot -> {
                            if (applySnapshotUpdate(offer.getId(), snapshot)) {
                                updatedCount.incrementAndGet();
                            }
                        }), 5)
                .collectList()
                .timeout(BATCH_TIMEOUT)
                .onErrorResume(error -> {
                    log.warn("Stale offer recheck batch aborted: {}", error.getMessage());
                    return reactor.core.publisher.Mono.empty();
                })
                .block();

        log.info("Stale offer verification completed: checked={}, updated={}",
                eligible.size(), updatedCount.get());
    }

    boolean applySnapshotUpdate(Long offerId, ScrapedOfferSnapshot snapshot) {
        if (offerId == null || snapshot == null) {
            return false;
        }

        return Boolean.TRUE.equals(transactionTemplate.execute(status -> {
            ProductOffer offer = offerRepository.findById(offerId).orElse(null);
            if (offer == null) {
                return false;
            }

            Instant verifiedAt = Instant.now();
            boolean priceChanged = false;

            if (snapshot.price() != null && snapshot.price().signum() > 0) {
                priceChanged = offer.getPrice() == null
                        || offer.getPrice().compareTo(snapshot.price()) != 0;
                offer.setPrice(snapshot.price());
            }
            if (snapshot.mrp() != null && snapshot.mrp().signum() > 0) {
                offer.setMrp(snapshot.mrp());
            }
            if (snapshot.availability() != null && snapshot.availability() != OfferAvailability.UNKNOWN) {
                offer.setAvailability(snapshot.availability());
            }
            if (snapshot.stockNote() != null && !snapshot.stockNote().isBlank()) {
                String trimmed = snapshot.stockNote().trim();
                offer.setStockNote(trimmed.length() <= 120 ? trimmed : trimmed.substring(0, 120));
            }
            offer.setLastVerifiedAt(verifiedAt);

            ProductOffer saved = offerRepository.save(offer);

            if (priceChanged) {
                PriceSnapshot priceSnapshot = new PriceSnapshot();
                priceSnapshot.setOffer(saved);
                priceSnapshot.setPrice(saved.getPrice());
                priceSnapshot.setCurrency(saved.getCurrency());
                snapshotRepository.save(priceSnapshot);
            }

            return true;
        }));
    }
}
