package com.pricecompare.pricecompare_backend.entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "price_snapshots",
        indexes = {
                @Index(name = "idx_snapshot_offer", columnList = "offer_id"),
                @Index(name = "idx_snapshot_recorded", columnList = "recorded_at")
        }
)

@Getter
@Setter
@NoArgsConstructor
public class PriceSnapshot {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "offer_id", nullable = false)
    private ProductOffer offer;

    @Column(nullable = false, precision = 12, scale = 2)
    private BigDecimal price;

    @Column(length = 3, nullable = false)
    private String currency = "INR";

    @Column(nullable = false, updatable = false)
    private Instant recordedAt;

    @PrePersist
    protected void onCreate() {
        recordedAt = Instant.now();
    }
}
