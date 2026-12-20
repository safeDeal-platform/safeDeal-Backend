package com.safedeal.domain.pricetrend.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.safedeal.domain.pricetrend.entity.PriceStatistics;

import java.time.Instant;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record PriceStatisticsResponse(
        String categoryCode,
        String period,
        int sampleCount,
        Integer medianPrice,
        Integer minPrice,
        Integer maxPrice,
        Instant calculatedAt,
        String message
) {

    public static final String INSUFFICIENT_MESSAGE = "해당 매물에 대한 시세 정보 부족";

    public static PriceStatisticsResponse of(PriceStatistics stat, String categoryCode, String periodCode) {
        return new PriceStatisticsResponse(
                categoryCode,
                periodCode,
                stat.getSampleCount(),
                stat.getMedianPrice(),
                stat.getMinPrice(),
                stat.getMaxPrice(),
                stat.getCalculatedAt(),
                null);
    }

    public static PriceStatisticsResponse insufficient(String categoryCode, String periodCode, int sampleCount) {
        return new PriceStatisticsResponse(
                categoryCode, periodCode, sampleCount, null, null, null, null, INSUFFICIENT_MESSAGE);
    }
}
