package com.pricecompare.pricecompare_backend.repository;

import com.pricecompare.pricecompare_backend.entity.PriceSnapshot;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface PriceSnapshotRepository extends JpaRepository<PriceSnapshot, Long> {
    List<PriceSnapshot> findByOfferIdOrderByRecordedAtDesc(Long offerId);
}
