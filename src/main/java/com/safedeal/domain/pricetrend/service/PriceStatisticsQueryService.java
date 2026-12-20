package com.safedeal.domain.pricetrend.service;

import com.safedeal.domain.pricetrend.dto.PriceStatisticsResponse;
import com.safedeal.domain.pricetrend.entity.PriceStatistics;
import com.safedeal.domain.pricetrend.entity.StatPeriod;
import com.safedeal.domain.pricetrend.repository.PriceStatisticsRepository;
import com.safedeal.global.exception.BusinessException;
import com.safedeal.global.exception.CommonErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PriceStatisticsQueryService {

    static final int MIN_RELIABLE_SAMPLE_COUNT = 5;

    private final PriceStatisticsRepository priceStatisticsRepository;

    public PriceStatisticsResponse getPriceStatistics(String categoryCode, String periodCode) {
        StatPeriod periodType = parsePeriod(periodCode);

        Optional<PriceStatistics> latest = priceStatisticsRepository
                .findFirstByCategoryAndPeriodTypeOrderByCalculatedAtDesc(categoryCode, periodType);

        if (latest.isEmpty()) {
            return PriceStatisticsResponse.insufficient(categoryCode, periodCode, 0);
        }
        PriceStatistics stat = latest.get();
        if (stat.getSampleCount() < MIN_RELIABLE_SAMPLE_COUNT) {
            return PriceStatisticsResponse.insufficient(categoryCode, periodCode, stat.getSampleCount());
        }
        return PriceStatisticsResponse.of(stat, categoryCode, periodCode);
    }

    private StatPeriod parsePeriod(String periodCode) {
        try {
            return StatPeriod.fromCode(periodCode);
        } catch (IllegalArgumentException e) {
            throw new BusinessException(CommonErrorCode.INVALID_INPUT, e.getMessage());
        }
    }
}
