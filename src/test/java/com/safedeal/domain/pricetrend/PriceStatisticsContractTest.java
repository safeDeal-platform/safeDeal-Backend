package com.safedeal.domain.pricetrend;

import com.safedeal.domain.pricetrend.entity.PriceStatistics;
import com.safedeal.domain.pricetrend.entity.StatPeriod;
import com.safedeal.domain.pricetrend.repository.PriceStatisticsRepository;
import com.safedeal.testsupport.IntegrationTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Transactional
@AutoConfigureMockMvc
class PriceStatisticsContractTest extends IntegrationTestSupport {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    PriceStatisticsRepository priceStatisticsRepository;

    @Test
    @DisplayName("로그인하지 않아도 시세를 조회한다")
    void anonymousCanReadPriceStatistics() throws Exception {
        priceStatisticsRepository.saveAndFlush(statistics(StatPeriod.D7, "2026-08-16T00:00:00Z"));

        mockMvc.perform(get("/api/price-statistics").param("categoryCode", "DIGITAL_PHONE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.medianPrice").value(900000));
    }

    @ParameterizedTest
    @EnumSource(StatPeriod.class)
    @DisplayName("기간은 순번이 아니라 이름(D7·D30)으로 저장한다")
    void periodIsStoredByName(StatPeriod period) {
        Long id = priceStatisticsRepository.saveAndFlush(statistics(period, "2026-08-16T00:00:00Z")).getId();

        assertThat(jdbcTemplate.queryForObject(
                "SELECT period_type FROM price_statistics WHERE id = ?", String.class, id))
                .isEqualTo(period.name());
    }

    @Test
    @DisplayName("같은 중분류와 같은 날짜 구간의 집계는 두 번 저장할 수 없다")
    void sameWindowCannotBeStoredTwice() {
        priceStatisticsRepository.saveAndFlush(statistics(StatPeriod.D7, "2026-08-16T00:00:00Z"));

        assertThatThrownBy(() -> priceStatisticsRepository.saveAndFlush(
                statistics(StatPeriod.D7, "2026-08-16T01:00:00Z")))
                .isInstanceOf(DataIntegrityViolationException.class)
                .hasMessageContaining("uk_price_statistics_category_period");
    }

    private static PriceStatistics statistics(StatPeriod period, String calculatedAt) {
        return PriceStatistics.builder()
                .category("DIGITAL_PHONE")
                .periodType(period)
                .periodStart(LocalDate.of(2026, 8, 9))
                .periodEnd(LocalDate.of(2026, 8, 16))
                .sampleCount(42)
                .avgPrice(920000)
                .medianPrice(900000)
                .minPrice(700000)
                .maxPrice(1200000)
                .stdDev(BigDecimal.ZERO)
                .calculatedAt(Instant.parse(calculatedAt))
                .build();
    }
}
