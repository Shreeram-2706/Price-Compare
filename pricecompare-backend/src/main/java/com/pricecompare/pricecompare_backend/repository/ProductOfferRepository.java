
package com.pricecompare.pricecompare_backend.repository;

import com.pricecompare.pricecompare_backend.entity.ProductOffer;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface ProductOfferRepository
        extends JpaRepository<ProductOffer, Long> {

    List<ProductOffer> findByProductId(Long productId);

    List<ProductOffer> findByRetailerId(Long retailerId);

    Optional<ProductOffer> findByRetailerIdAndRetailerProductId(
            Long retailerId,
            String retailerProductId
    );

    List<ProductOffer> findByProductIdOrderByPriceAsc(Long productId);

    List<ProductOffer> findByLastVerifiedAtIsNullOrLastVerifiedAtBeforeOrderByLastVerifiedAtAsc(
            Instant cutoff,
            Pageable pageable
    );
}
