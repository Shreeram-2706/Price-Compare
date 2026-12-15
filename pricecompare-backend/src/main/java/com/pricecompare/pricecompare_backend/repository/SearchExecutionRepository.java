package com.pricecompare.pricecompare_backend.repository;

import com.pricecompare.pricecompare_backend.entity.SearchExecution;
import com.pricecompare.pricecompare_backend.enums.SearchStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface SearchExecutionRepository extends JpaRepository<SearchExecution, Long> {
    List<SearchExecution> findByStatus(SearchStatus status);
    List<SearchExecution> findAllByOrderByCreatedAtDesc();
}
