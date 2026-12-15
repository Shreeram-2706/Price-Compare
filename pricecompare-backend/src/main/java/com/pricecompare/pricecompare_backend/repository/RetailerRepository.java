package com.pricecompare.pricecompare_backend.repository;

import com.pricecompare.pricecompare_backend.entity.Retailer;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.List;

public interface RetailerRepository extends JpaRepository<Retailer, Long> {
    Optional<Retailer> findByNameIgnoreCase(String name);
    Optional<Retailer> findByDomainIgnoreCase(String domain);
    boolean existsByDomainIgnoreCase(String domain);
    List<Retailer> findByActiveTrue();
}
