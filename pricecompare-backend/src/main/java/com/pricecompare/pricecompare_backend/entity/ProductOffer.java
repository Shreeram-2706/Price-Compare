package com.pricecompare.pricecompare_backend.entity;

import com.pricecompare.pricecompare_backend.enums.OfferAvailability;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "product_offers", uniqueConstraints = {
                @UniqueConstraint(name = "uk_retailer_product", columnNames = {"retailer_id", "retailer_product_id"})
        },
        indexes = {
                @Index(name = "idx_offer_product", columnList = "product_id"),
                @Index(name = "idx_offer_retailer", columnList = "retailer_id")
        }
)
@Getter
@Setter
@NoArgsConstructor
public class ProductOffer {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "product_id", nullable = false)
    private Product product;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "retailer_id", nullable = false)
    private Retailer retailer;

    @Column(name = "retailer_product_id", length = 200)
    private String retailerProductId;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal price;

    @Column(precision = 12, scale = 2)
    private BigDecimal mrp;

    @Column(length = 3, nullable = false)
    private String currency = "INR";

    @Column(length = 500)
    private String productUrl;

    @Column(length = 1000)
    private String imageUrl;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private OfferAvailability availability = OfferAvailability.UNKNOWN;

    @Column(nullable = false, length = 50)
    private String sourceProvider;

    @Column(length = 255)
    private String deliveryInfo;

    @Column(length = 120)
    private String stockNote;

    private Instant lastVerifiedAt;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    private Instant updatedAt;

    @PrePersist
    protected void onCreate() {
        createdAt = Instant.now();
        updatedAt = createdAt;
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = Instant.now();
    }
}
