package com.pricecompare.pricecompare_backend.entity;

import com.pricecompare.pricecompare_backend.enums.SearchStatus;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

@Entity
@Table(name = "search_executions",
        indexes = {
                @Index(name = "idx_search_created", columnList = "created_at"),
                @Index(name = "idx_search_status", columnList = "status")
        }
)
@Getter
@Setter
@NoArgsConstructor
public class SearchExecution {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 500)
    private String query;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private SearchStatus status = SearchStatus.PENDING;

    @Column(nullable = false)
    private Integer resultCount = 0;

    private Instant startedAt;

    private Instant completedAt;

    @Column(nullable = false, updatable = false)
    private Instant createdAt;

    @PrePersist
    protected void onCreate() {
        createdAt = Instant.now();
    }
}
