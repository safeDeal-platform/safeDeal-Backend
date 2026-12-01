package com.safedeal.domain.listing.repository;

import com.safedeal.domain.listing.entity.ItemCondition;
import com.safedeal.domain.listing.entity.Listing;
import com.safedeal.domain.listing.entity.ListingStatus;
import com.safedeal.domain.listing.entity.SoldSource;
import com.safedeal.global.util.PublicId;
import com.safedeal.testsupport.IntegrationTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * ML-32 (Q3) listings.status_changed_at — 등록 때 created_at과 같고, 상태를 바꾸는 벌크 UPDATE
 * (판매완료·되돌리기·삭제)가 넘긴 처리 시각({@code now})으로 함께 바꾼다.
 */
class ListingStatusChangedAtTest extends IntegrationTestSupport {

    private static final long SELLER_ID = 1L;
    private static final Instant NOW = Instant.parse("2026-10-01T12:00:00Z");

    @Autowired ListingRepository listingRepository;
    @Autowired CategoryRepository categoryRepository;
    @Autowired JdbcTemplate jdbc;

    private final List<Long> createdIds = new ArrayList<>();

    @AfterEach
    void clear() {
        listingRepository.deleteAllByIdInBatch(createdIds);
        createdIds.clear();
    }

    @Test
    @DisplayName("ML-32 등록하면 status_changed_at은 created_at과 같다")
    void registerSetsCreatedAt() {
        Listing listing = saveActive();

        assertThat(column("status_changed_at", listing)).isEqualTo(column("created_at", listing));
    }

    @Test
    @DisplayName("ML-32 판매완료(markSoldByOwner)는 status_changed_at을 처리 시각으로 바꾼다")
    void markSoldUpdates() {
        Listing listing = saveActive();

        assertThat(listingRepository.markSoldByOwner(listing.getId(), SELLER_ID, NOW)).isEqualTo(1);

        assertThat(column("status_changed_at", listing)).isEqualTo(NOW);
    }

    @Test
    @DisplayName("ML-32 되돌리기(restoreManualSoldByOwner)는 status_changed_at을 처리 시각으로 바꾼다")
    void restoreUpdates() {
        Listing listing = saveActive();
        listingRepository.markSoldByOwner(listing.getId(), SELLER_ID, NOW);
        Instant later = NOW.plus(Duration.ofHours(1));

        int affected = listingRepository.restoreManualSoldByOwner(listing.getId(), SELLER_ID,
                later.minus(Duration.ofHours(24)), later,
                ListingStatus.ACTIVE, ListingStatus.SOLD, SoldSource.MANUAL);

        assertThat(affected).isEqualTo(1);
        assertThat(column("status_changed_at", listing)).isEqualTo(later);
    }

    @Test
    @DisplayName("ML-32 삭제(softDeleteByOwner)는 status_changed_at을 처리 시각으로 바꾼다")
    void softDeleteUpdates() {
        Listing listing = saveActive();

        assertThat(listingRepository.softDeleteByOwner(
                listing.getId(), SELLER_ID, NOW, ListingStatus.ACTIVE)).isEqualTo(1);

        assertThat(column("status_changed_at", listing)).isEqualTo(NOW);
    }

    private Listing saveActive() {
        Listing listing = listingRepository.saveAndFlush(Listing.register(PublicId.generate(), SELLER_ID,
                "아이폰", "설명", 950_000, categoryRepository.findByCode("DIGITAL_PHONE").orElseThrow(),
                ItemCondition.USED, "서울특별시", "강남구", false));
        createdIds.add(listing.getId());
        return listing;
    }

    /** Hibernate가 UTC 벽시계로 저장하므로 LocalDateTime으로 읽어 UTC로 해석한다. */
    private Instant column(String name, Listing listing) {
        return jdbc.queryForObject("SELECT " + name + " FROM listings WHERE id = ?",
                LocalDateTime.class, listing.getId()).toInstant(ZoneOffset.UTC);
    }
}
