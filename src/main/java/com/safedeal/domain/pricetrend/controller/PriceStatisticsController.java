package com.safedeal.domain.pricetrend.controller;

import com.safedeal.domain.pricetrend.dto.PriceStatisticsResponse;
import com.safedeal.domain.pricetrend.service.PriceStatisticsQueryService;
import com.safedeal.global.response.ApiResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/price-statistics")
@RequiredArgsConstructor
public class PriceStatisticsController {

    private final PriceStatisticsQueryService priceStatisticsQueryService;

    @GetMapping
    public ApiResponse<PriceStatisticsResponse> getPriceStatistics(
            @RequestParam String categoryCode,
            @RequestParam(defaultValue = "7d") String period) {
        return ApiResponse.success(
                priceStatisticsQueryService.getPriceStatistics(categoryCode, period));
    }
}
