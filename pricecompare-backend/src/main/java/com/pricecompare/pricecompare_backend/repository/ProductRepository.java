
package com.pricecompare.pricecompare_backend.repository;

import com.pricecompare.pricecompare_backend.entity.Product;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface ProductRepository extends JpaRepository<Product, Long> {
    Optional<Product> findByGtin(String gtin);
    boolean existsByGtin(String gtin);
    Optional<Product> findFirstByNameIgnoreCase(String name);
    List<Product> findTop100ByNameContainingIgnoreCase(String keyword);
}
