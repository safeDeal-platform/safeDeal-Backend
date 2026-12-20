package com.safedeal.domain.pricetrend.repository;

import com.safedeal.domain.pricetrend.entity.PriceStatistics;
import com.safedeal.domain.pricetrend.entity.StatPeriod;
import com.safedeal.testsupport.IntegrationTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

@Transactional
class PriceStatisticsRepositoryTest extends IntegrationTestSupport {

    @Autowired
    PriceStatisticsRepository priceStatisticsRepository;

    private static final String CATEGORY = "DIGITAL_PHONE";

    private PriceStatistics stat(StatPeriod period, LocalDate start, LocalDate end, Instant calculatedAt) {
        return PriceStatistics.builder()
                .category(CATEGORY)
                .periodType(period)
                .periodStart(start)
                .periodEnd(end)
                .sampleCount(42)
                .avgPrice(920000)
                .medianPrice(900000)
                .minPrice(700000)
                .maxPrice(1200000)
                .stdDev(new BigDecimal("12345.67"))
                .calculatedAt(calculatedAt)
                .build();
    }

    @Test
    @DisplayName("같은 중분류·기간이면 calculated_at이 가장 최신인 집계를 돌려준다")
    void returnsLatestByCalculatedAt() {
        priceStatisticsRepository.save(stat(StatPeriod.D7,
                LocalDate.of(2026, 8, 2), LocalDate.of(2026, 8, 9), Instant.parse("2026-08-09T00:00:00Z")));
        PriceStatistics newer = priceStatisticsRepository.save(stat(StatPeriod.D7,
                LocalDate.of(2026, 8, 9), LocalDate.of(2026, 8, 16), Instant.parse("2026-08-16T00:00:00Z")));

        Optional<PriceStatistics> result = priceStatisticsRepository
                .findFirstByCategoryAndPeriodTypeOrderByCalculatedAtDesc(CATEGORY, StatPeriod.D7);

        assertThat(result).get().extracting(PriceStatistics::getId).isEqualTo(newer.getId());
    }

    @Test
    @DisplayName("기간 종류(7d/30d)로 구분해 조회한다")
    void filtersByPeriodType() {
        priceStatisticsRepository.save(stat(StatPeriod.D7,
                LocalDate.of(2026, 8, 9), LocalDate.of(2026, 8, 16), Instant.parse("2026-08-16T00:00:00Z")));
        PriceStatistics d30 = priceStatisticsRepository.save(stat(StatPeriod.D30,
                LocalDate.of(2026, 7, 17), LocalDate.of(2026, 8, 16), Instant.parse("2026-08-16T00:00:00Z")));

        Optional<PriceStatistics> result = priceStatisticsRepository
                .findFirstByCategoryAndPeriodTypeOrderByCalculatedAtDesc(CATEGORY, StatPeriod.D30);

        assertThat(result).get().extracting(PriceStatistics::getId).isEqualTo(d30.getId());
    }

    @Test
    @DisplayName("집계가 없는 중분류는 빈 결과다")
    void emptyForUnknownCategory() {
        Optional<PriceStatistics> result = priceStatisticsRepository
                .findFirstByCategoryAndPeriodTypeOrderByCalculatedAtDesc("UNKNOWN", StatPeriod.D7);

        assertThat(result).isEmpty();
    }
}
