package com.safedeal.domain.report.repository;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Repository;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

@Slf4j
@Repository
@RequiredArgsConstructor
public class ReportDailyLimiter {

    private static final String KEY_PREFIX = "rate:v1:";
    private static final String ROUTE = ":report:";
    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final DateTimeFormatter DAY = DateTimeFormatter.BASIC_ISO_DATE;

    private static final int DAILY_LIMIT = 10;

    private final StringRedisTemplate redisTemplate;
    private final RedisScript<Long> rateLimitScript;

    public boolean tryAcquire(Long reporterId, Instant now) {
        LocalDate today = now.atZone(KST).toLocalDate();
        try {
            Long count = redisTemplate.execute(
                    rateLimitScript,
                    List.of(KEY_PREFIX + reporterId + ROUTE + today.format(DAY)),
                    String.valueOf(secondsUntilMidnight(today, now)));
            return count == null || count <= DAILY_LIMIT;
        } catch (RuntimeException e) {
            log.warn("신고 하루 한도 조회 실패 - fail-open으로 통과시킨다. reason={}", e.getClass().getSimpleName());
            return true;
        }
    }

    private static long secondsUntilMidnight(LocalDate today, Instant now) {
        Duration left = Duration.between(now, today.plusDays(1).atStartOfDay(KST).toInstant());
        return left.getNano() == 0 ? left.getSeconds() : left.getSeconds() + 1;
    }
}
