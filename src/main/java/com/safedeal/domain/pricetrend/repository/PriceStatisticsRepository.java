package com.safedeal.domain.pricetrend.repository;

import com.safedeal.domain.pricetrend.entity.PriceStatistics;
import com.safedeal.domain.pricetrend.entity.StatPeriod;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface PriceStatisticsRepository extends JpaRepository<PriceStatistics, Long> {

    Optional<PriceStatistics> findFirstByCategoryAndPeriodTypeOrderByCalculatedAtDesc(
            String category, StatPeriod periodType);
}
