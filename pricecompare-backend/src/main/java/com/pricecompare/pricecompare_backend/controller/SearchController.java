package com.pricecompare.pricecompare_backend.controller;

import com.pricecompare.pricecompare_backend.dto.request.SearchRequest;
import com.pricecompare.pricecompare_backend.dto.response.SearchResponse;
import com.pricecompare.pricecompare_backend.service.SearchService;

import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/search")
@CrossOrigin(origins = "http://localhost:5173")
public class SearchController {
    private final SearchService searchService;

    public SearchController(SearchService searchService) {
        this.searchService = searchService;
    }

    @PostMapping
    public ResponseEntity<SearchResponse> search(@Valid @RequestBody SearchRequest request) {
        SearchResponse response = searchService.search(request);
        return ResponseEntity.ok(response);
    }
}
