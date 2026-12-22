package com.safedeal.domain.pricetrend.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(
        name = "price_statistics",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_price_statistics_category_period",
                columnNames = {"category", "period_start", "period_end"}),
        indexes = @Index(
                name = "idx_price_statistics_category_period_type",
                columnList = "category, period_type, calculated_at")
)
public class PriceStatistics {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 30)
    private String category;

    @Column(name = "category_snapshot", length = 100)
    private String categorySnapshot;

    @Enumerated(EnumType.STRING)
    @Column(name = "period_type", nullable = false, length = 10)
    private StatPeriod periodType;

    @Column(name = "period_start", nullable = false)
    private LocalDate periodStart;

    @Column(name = "period_end", nullable = false)
    private LocalDate periodEnd;

    @Column(name = "sample_count", nullable = false)
    private int sampleCount;

    @Column(name = "avg_price", nullable = false)
    private int avgPrice;

    @Column(name = "median_price", nullable = false)
    private int medianPrice;

    @Column(name = "min_price", nullable = false)
    private int minPrice;

    @Column(name = "max_price", nullable = false)
    private int maxPrice;

    @Column(name = "std_dev", nullable = false, precision = 10, scale = 2)
    private BigDecimal stdDev;

    @Column(name = "calculated_at", nullable = false)
    private Instant calculatedAt;

    @Builder
    private PriceStatistics(String category, String categorySnapshot, StatPeriod periodType,
                            LocalDate periodStart, LocalDate periodEnd,
                            int sampleCount, int avgPrice, int medianPrice,
                            int minPrice, int maxPrice, BigDecimal stdDev,
                            Instant calculatedAt) {
        this.category = category;
        this.categorySnapshot = categorySnapshot;
        this.periodType = periodType;
        this.periodStart = periodStart;
        this.periodEnd = periodEnd;
        this.sampleCount = sampleCount;
        this.avgPrice = avgPrice;
        this.medianPrice = medianPrice;
        this.minPrice = minPrice;
        this.maxPrice = maxPrice;
        this.stdDev = stdDev;
        this.calculatedAt = calculatedAt;
    }
}
