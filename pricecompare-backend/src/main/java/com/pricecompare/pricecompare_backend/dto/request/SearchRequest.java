package com.pricecompare.pricecompare_backend.dto.request;

import com.pricecompare.pricecompare_backend.enums.SortOption;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.Map;

public record SearchRequest(
        @NotBlank(message = "Search query cannot be empty")
        @Size(max = 200, message = "Search query cannot exceed 200 characters")
        String query,
        SortOption sortBy,
        Boolean bulkOrder,
        @Min(value = 1, message = "Order quantity must be at least 1")
        @Max(value = 100000, message = "Order quantity cannot exceed 100000")
        Integer orderQuantity,
        @Size(max = 120)
        String deliveryLocation,
        @Size(max = 120)
        String expectedDeliveryDate,
        Map<String, String> requiredSpecs
) {
    public SearchRequest(String query, SortOption sortBy) {
        this(query, sortBy, Boolean.TRUE, 1, null, null, Map.of());
    }

    public SearchRequest(String query, SortOption sortBy, Boolean bulkOrder, Integer orderQuantity) {
        this(query, sortBy, bulkOrder, orderQuantity, null, null, Map.of());
    }

    public boolean isBulkPriority() {
        return bulkOrder == null || bulkOrder || (orderQuantity != null && orderQuantity > 1);
    }

    public int resolvedOrderQuantity() {
        return orderQuantity != null && orderQuantity >= 1 ? orderQuantity : 1;
    }
}
