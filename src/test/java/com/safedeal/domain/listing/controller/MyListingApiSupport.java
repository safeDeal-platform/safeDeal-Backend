package com.safedeal.domain.listing.controller;

import com.safedeal.domain.listing.entity.ItemCondition;
import com.safedeal.domain.listing.entity.Listing;
import com.safedeal.domain.user.entity.User;
import com.safedeal.global.response.CursorCodec;
import com.safedeal.global.util.PublicId;
import com.safedeal.testsupport.MutableClock;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * GET /api/users/me/listings — 내 매물 목록 (케이스 문서 .claude/notes/my-listings-cases.md, ML-01~45)
 * 통합 테스트의 공통 준비물. 실제 JWT·시큐리티 필터·실제 MySQL을 끝까지 통과시킨다.
 *
 * <p>DRAFT·BLOCKED·DELETED·결제 판매(PAYMENT)는 다른 도메인이 만드는 상태라 SQL로 직접 바꾼다(Q14).
 * 시계를 움직인 테스트가 다른 테스트에 새지 않도록 끝나면 {@link MutableClock#reset()}한다.
 */
abstract class MyListingApiSupport extends ListingDetailApiSupport {

    static final String MY_LISTINGS = "/api/users/me/listings";

    /** 합의한 항목 키 11개(Q8). thumbnailUrl·verificationBadge(Q4)·사유·내부 컬럼은 없다. */
    static final Set<String> MY_LISTING_KEYS = Set.of(
            "publicId", "title", "price", "status", "soldSource", "viewCount", "favoriteCount",
            "version", "createdAt", "statusChangedAt", "revertibleUntil");

    static final Instant T0 = Instant.parse("2026-09-01T00:00:00Z");

    @Autowired MutableClock clock;
    @Autowired CursorCodec cursorCodec;

    /** 부모의 정리 목록 밖에서 직접 저장한 매물(검증 대기 등록). */
    private final List<Long> ownSavedIds = new ArrayList<>();

    @AfterEach
    void resetClockAndOwnSaved() {
        clock.reset();
        for (Long id : ownSavedIds) {
            jdbc.update("DELETE FROM listing_favorites WHERE listing_id = ?", id);
        }
        listingRepository.deleteAllByIdInBatch(ownSavedIds);
        ownSavedIds.clear();
    }

    // ── 준비 데이터 ────────────────────────────────────────

    /**
     * 검증 구간을 켠 채 등록한 것과 같은 PENDING_VERIFICATION 매물.
     * 공유 빈의 verificationEnabled를 바꾸지 않으려고 엔티티 생성(Listing.register(..., true))으로 직접 저장한다.
     */
    Listing pendingListingOf(User seller) {
        Listing listing = listingRepository.saveAndFlush(Listing.register(PublicId.generate(), seller.getId(),
                "아이폰", "설명", 950_000, categoryRepository.findByCode("DIGITAL_PHONE").orElseThrow(),
                ItemCondition.USED, "서울특별시", "강남구", true));
        ownSavedIds.add(listing.getId());
        return listing;
    }

    /** 등록 시각을 직접 정한 ACTIVE 매물 — 정렬·커서 테스트가 NOW(6) 동률에 흔들리지 않게. */
    Listing listingAt(User seller, Instant createdAt) {
        Listing listing = listingOf(seller);
        sql("UPDATE listings SET created_at = ? WHERE id = ?", utc(createdAt), listing.getId());
        return listing;
    }

    /** 상태를 SQL로 바꾼다. DELETED는 실제 삭제처럼 deleted_at도 채운다. */
    Listing withStatus(Listing listing, String status) {
        if ("DELETED".equals(status)) {
            sql("UPDATE listings SET status = 'DELETED', deleted_at = NOW(6) WHERE id = ?", listing.getId());
        } else {
            sql("UPDATE listings SET status = ? WHERE id = ?", status, listing.getId());
        }
        return listing;
    }

    /** 판매완료를 SQL로 만든다(soldSource = MANUAL | PAYMENT). */
    Listing soldAt(Listing listing, String soldSource, Instant soldAt) {
        sql("UPDATE listings SET status = 'SOLD', sold_source = ?, sold_at = ? WHERE id = ?",
                soldSource, utc(soldAt), listing.getId());
        return listing;
    }

    /** Hibernate가 hibernate.jdbc.time_zone=UTC로 저장하므로 직접 넣는 시각도 UTC 벽시계 문자열로 맞춘다. */
    static String utc(Instant at) {
        return DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSSSSS").withZone(ZoneOffset.UTC).format(at);
    }

    /** DB에 저장된 시각 컬럼을 Instant로 읽는다. */
    Instant dbInstant(String column, Listing listing) {
        return jdbc.queryForObject("SELECT " + column + " FROM listings WHERE id = ?",
                LocalDateTime.class, listing.getId()).toInstant(ZoneOffset.UTC);
    }

    long dbVersion(Listing listing) {
        return jdbc.queryForObject("SELECT version FROM listings WHERE id = ?", Long.class, listing.getId());
    }

    // ── 요청 ──────────────────────────────────────────────

    MockHttpServletRequestBuilder mine(User user) {
        return get(MY_LISTINGS).header(HttpHeaders.AUTHORIZATION, bearer(user));
    }

    /** 200을 기대하고 data를 돌려준다. */
    Map<String, Object> myListings(MockHttpServletRequestBuilder request) throws Exception {
        MvcResult result = mockMvc.perform(request).andExpect(status().isOk()).andReturn();
        return dataOf(result);
    }

    Map<String, Object> myListings(User user) throws Exception {
        return myListings(mine(user));
    }

    /** 400 C001을 기대한다. */
    ResultActions expectInvalid(MockHttpServletRequestBuilder request) throws Exception {
        return mockMvc.perform(request)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("C001"));
    }

    ResultActions changeStatus(User seller, Listing listing, String action) throws Exception {
        return mockMvc.perform(patch("/api/listings/" + listing.getPublicId() + "/status")
                .header(HttpHeaders.AUTHORIZATION, bearer(seller))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"action\":\"" + action + "\"}"));
    }

    ResultActions update(User seller, String publicId, String title, long version) throws Exception {
        return mockMvc.perform(patch("/api/listings/" + publicId)
                .header(HttpHeaders.AUTHORIZATION, bearer(seller))
                .contentType(MediaType.APPLICATION_JSON)
                .content("""
                        {"title":"%s","price":950000,"categoryCode":"DIGITAL_PHONE","description":"설명",
                         "itemCondition":"USED","regionSido":"서울특별시","regionSigungu":"강남구","version":%d}
                        """.formatted(title, version)));
    }

    // ── 응답 읽기 ──────────────────────────────────────────

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> itemsOf(Map<String, Object> data) {
        return (List<Map<String, Object>>) data.get("items");
    }

    static List<Object> publicIdsOf(Map<String, Object> data) {
        return itemsOf(data).stream().map(item -> item.get("publicId")).toList();
    }

    static Map<String, Object> itemOf(Map<String, Object> data, Listing listing) {
        return itemsOf(data).stream()
                .filter(item -> listing.getPublicId().equals(item.get("publicId")))
                .findFirst()
                .orElseThrow(() -> new AssertionError("목록에 없음: " + listing.getPublicId()));
    }

    static Instant instantOf(Map<String, Object> item, String key) {
        return Instant.parse((String) item.get(key));
    }

    static long longOf(Map<String, Object> item, String key) {
        return ((Number) item.get(key)).longValue();
    }
}
