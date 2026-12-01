package com.safedeal.domain.listing.controller;

import com.safedeal.domain.listing.entity.Listing;
import com.safedeal.domain.user.entity.User;
import com.safedeal.global.security.JwtProperties;
import com.safedeal.global.security.JwtTokenProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * GET /api/users/me/listings — 상태 필터·응답 필드·인증·헤더 (ML-01~06, 20~27, 29, 33, 34, 43, 45).
 * 페이지·커서는 {@link MyListingPagingApiTest}, 상태 전이 뒤 값은 {@link MyListingStateApiTest}.
 */
class MyListingApiTest extends MyListingApiSupport {

    @Autowired JwtProperties jwtProperties;

    // ── 기본·상태 필터 ─────────────────────────────────────

    @Test
    @DisplayName("ML-01 ACTIVE 1건·SOLD 1건 판매자가 필터 없이 보면 200, 2건이고 값이 DB와 같다")
    void returnsOwnListingsMatchingDb() throws Exception {
        User me = user();
        Listing active = listingAt(me, T0.plusSeconds(2));
        Listing sold = soldAt(listingAt(me, T0.plusSeconds(1)), "MANUAL", T0.plusSeconds(10));

        Map<String, Object> data = myListings(me);

        assertThat(publicIdsOf(data)).containsExactly(active.getPublicId(), sold.getPublicId());
        assertMatchesDb(itemOf(data, active), active, "ACTIVE", null);
        assertMatchesDb(itemOf(data, sold), sold, "SOLD", "MANUAL");
    }

    @Test
    @DisplayName("ML-02 여섯 상태를 하나씩 가진 판매자가 필터 없이 보면 DELETED만 빠진 5건")
    void allStatusesExceptDeleted() throws Exception {
        User me = user();
        Map<String, Listing> byStatus = oneOfEachStatus(me);

        Map<String, Object> data = myListings(me);

        assertThat(publicIdsOf(data)).containsExactlyInAnyOrder(
                byStatus.get("DRAFT").getPublicId(), byStatus.get("PENDING_VERIFICATION").getPublicId(),
                byStatus.get("ACTIVE").getPublicId(), byStatus.get("SOLD").getPublicId(),
                byStatus.get("BLOCKED").getPublicId());
    }

    @ParameterizedTest(name = "ML-03 status={0}")
    @ValueSource(strings = {"DRAFT", "PENDING_VERIFICATION", "ACTIVE", "SOLD", "BLOCKED"})
    @DisplayName("ML-03 status=<값>이면 그 상태 매물만 나온다")
    void filtersBySingleStatus(String status) throws Exception {
        User me = user();
        Map<String, Listing> byStatus = oneOfEachStatus(me);

        Map<String, Object> data = myListings(mine(me).param("status", status));

        assertThat(publicIdsOf(data)).containsExactly(byStatus.get(status).getPublicId());
        assertThat(itemsOf(data).get(0)).containsEntry("status", status);
    }

    @Test
    @DisplayName("ML-04 status=DELETED는 400 C001 (Q1)")
    void deletedFilterIsRejected() throws Exception {
        expectInvalid(mine(user()).param("status", "DELETED"));
    }

    @ParameterizedTest(name = "ML-05 status={0}")
    @ValueSource(strings = {"FOO", "active"})
    @DisplayName("ML-05 없는 값·소문자 status는 400 C001이고 파라미터 이름과 값을 알려 준다 (Q10)")
    void unknownOrLowercaseStatusIsRejected(String value) throws Exception {
        expectInvalid(mine(user()).param("status", value))
                .andExpect(jsonPath("$.error.message")
                        .value("'status' 파라미터의 값 '%s'이(가) 올바르지 않습니다.".formatted(value)));
    }

    @Test
    @DisplayName("ML-06 status= (빈 값)은 생략과 같다 — DELETED만 빠진 5건")
    void emptyStatusMeansAll() throws Exception {
        User me = user();
        oneOfEachStatus(me);

        Map<String, Object> empty = myListings(mine(me).param("status", ""));

        assertThat(itemsOf(empty)).hasSize(5);
        assertThat(publicIdsOf(empty)).isEqualTo(publicIdsOf(myListings(me)));
    }

    // ── 인증·권한 ──────────────────────────────────────────

    @Test
    @DisplayName("ML-20 토큰이 없으면 401 C005")
    void withoutTokenIsUnauthorized() throws Exception {
        mockMvc.perform(get(MY_LISTINGS))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("C005"));
    }

    @Test
    @DisplayName("ML-20 만료된 토큰·다른 키로 서명한 토큰은 401 C005")
    void expiredOrForgedTokenIsUnauthorized() throws Exception {
        User me = user();
        String expired = providerWith(jwtProperties.getSecret(), Duration.ofMinutes(-1))
                .issueAccess(me.getId(), "USER").value();
        String forged = providerWith("another-secret-key-for-forgery-test-32bytes!", Duration.ofMinutes(30))
                .issueAccess(me.getId(), "USER").value();

        for (String token : List.of(expired, forged)) {
            mockMvc.perform(get(MY_LISTINGS).header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.error.code").value("C005"));
        }
    }

    @Test
    @DisplayName("ML-21 쿼리에 남의 sellerId를 붙여도 무시하고 토큰 주인의 매물만 준다")
    void ignoresSellerIdParam() throws Exception {
        User me = user();
        User other = user();
        Listing mine = listingOf(me);
        listingOf(other);

        Map<String, Object> data = myListings(mine(me).param("sellerId", String.valueOf(other.getId())));

        assertThat(publicIdsOf(data)).containsExactly(mine.getPublicId());
    }

    @ParameterizedTest(name = "ML-22 {0}")
    @ValueSource(strings = {
            "UPDATE users SET deleted_at = NOW(6) WHERE id = ?",
            "UPDATE users SET status = 'SUSPENDED' WHERE id = ?"})
    @DisplayName("ML-22 탈퇴·정지 계정의 유효한 토큰도 200이고 본인 매물을 준다 (Q7, 찜 목록 선례)")
    void withdrawnOrSuspendedStillSeesOwn(String accountChange) throws Exception {
        User me = user();
        Listing mine = listingOf(me);
        sql(accountChange, me.getId());

        assertThat(publicIdsOf(myListings(me))).containsExactly(mine.getPublicId());
    }

    @Test
    @DisplayName("ML-23 관리자 토큰도 관리자 본인 매물만 준다")
    void adminSeesOnlyOwn() throws Exception {
        User admin = user();
        sql("UPDATE users SET role = 'ADMIN' WHERE id = ?", admin.getId());
        Listing adminListing = listingOf(admin);
        listingOf(user());

        Map<String, Object> data = myListings(
                get(MY_LISTINGS).header(HttpHeaders.AUTHORIZATION, bearer(admin.getId(), "ADMIN")));

        assertThat(publicIdsOf(data)).containsExactly(adminListing.getPublicId());
    }

    @Test
    @DisplayName("ML-24 status는 ACTIVE인데 deleted_at이 찬 어긋난 행은 필터 없이도, status=ACTIVE로도 빠진다")
    void inconsistentDeletedRowIsExcluded() throws Exception {
        User me = user();
        Listing visible = listingAt(me, T0.plusSeconds(2));
        Listing broken = listingAt(me, T0.plusSeconds(1));
        sql("UPDATE listings SET deleted_at = NOW(6) WHERE id = ?", broken.getId());

        assertThat(publicIdsOf(myListings(me))).containsExactly(visible.getPublicId());
        assertThat(publicIdsOf(myListings(mine(me).param("status", "ACTIVE"))))
                .containsExactly(visible.getPublicId());
    }

    // ── 응답 필드 ──────────────────────────────────────────

    @Test
    @DisplayName("ML-25 본인의 BLOCKED 매물은 실제 title·price·status·version이 나오고 사유 같은 키는 없다")
    void blockedOwnListingShowsRealValues() throws Exception {
        User me = user();
        Listing blocked = withStatus(listingOf(me), "BLOCKED");

        Map<String, Object> item = itemsOf(myListings(me)).get(0);

        assertThat(item).containsEntry("publicId", blocked.getPublicId())
                .containsEntry("title", "아이폰")
                .containsEntry("price", 950_000)
                .containsEntry("status", "BLOCKED");
        assertThat(longOf(item, "version")).isEqualTo(dbVersion(blocked));
        assertThat(item.keySet()).containsExactlyInAnyOrderElementsOf(MY_LISTING_KEYS);
    }

    @Test
    @DisplayName("ML-26 ML-31 ML-35 항목 키는 합의한 11개와 정확히 같고, data는 items·nextCursor·hasNext뿐이다")
    void responseKeysAreWhitelisted() throws Exception {
        User me = user();
        listingAt(me, T0.plusSeconds(2));
        soldAt(listingAt(me, T0.plusSeconds(1)), "MANUAL", T0.plusSeconds(10));

        Map<String, Object> data = myListings(me);

        assertThat(data.keySet()).containsExactlyInAnyOrder("items", "nextCursor", "hasNext");
        assertThat(itemsOf(data)).hasSize(2).allSatisfy(item ->
                assertThat(item.keySet()).containsExactlyInAnyOrderElementsOf(MY_LISTING_KEYS));
    }

    @Test
    @DisplayName("ML-27 ML-29 다섯 상태 모두 version은 DB와 같은 숫자, price는 실제 가격이다")
    void versionAndPriceInAllStatuses() throws Exception {
        User me = user();
        Map<String, Listing> byStatus = oneOfEachStatus(me);

        Map<String, Object> data = myListings(me);

        assertThat(itemsOf(data)).hasSize(5);
        for (String status : List.of("DRAFT", "PENDING_VERIFICATION", "ACTIVE", "SOLD", "BLOCKED")) {
            Listing listing = byStatus.get(status);
            Map<String, Object> item = itemOf(data, listing);
            assertThat(item.get("version")).as(status).isInstanceOf(Number.class);
            assertThat(longOf(item, "version")).as(status).isEqualTo(dbVersion(listing));
            assertThat(item.get("price")).as(status).isEqualTo(950_000);
        }
    }

    @Test
    @DisplayName("ML-33 favoriteCount는 찜 2건이면 2, 없으면 0")
    void favoriteCountIsReal() throws Exception {
        User me = user();
        Listing popular = listingAt(me, T0.plusSeconds(2));
        Listing lonely = listingAt(me, T0.plusSeconds(1));
        favorite(user().getId(), popular);
        favorite(user().getId(), popular);

        Map<String, Object> data = myListings(me);

        assertThat(itemOf(data, popular)).containsEntry("favoriteCount", 2);
        assertThat(itemOf(data, lonely)).containsEntry("favoriteCount", 0);
    }

    @Test
    @DisplayName("ML-34 viewCount는 DB의 view_count와 같다")
    void viewCountMatchesDb() throws Exception {
        User me = user();
        Listing listing = listingOf(me);
        sql("UPDATE listings SET view_count = 7 WHERE id = ?", listing.getId());

        assertThat(itemsOf(myListings(me)).get(0)).containsEntry("viewCount", 7);
    }

    // ── 헤더·회귀 ──────────────────────────────────────────

    @Test
    @DisplayName("ML-45 200 응답의 Cache-Control에 no-store가 있다 (Q11)")
    void responseIsNotCached() throws Exception {
        User me = user();
        listingOf(me);

        mockMvc.perform(mine(me))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CACHE_CONTROL, containsString("no-store")));
    }

    @Test
    @DisplayName("ML-43 공개 목록 GET /api/listings는 판매자 본인 토큰이어도 BLOCKED·PENDING·DRAFT·DELETED를 보여 주지 않는다")
    void publicListStillHidesNonActive() throws Exception {
        // 회귀 방지용 — 지금 코드로도 통과하는 것이 정상이다(설계상 Green). 상세 404는 LD-14가 지킨다.
        // 등록 시각을 지금으로 둬야 공개 목록 첫 페이지(최신순)에 들어온다.
        User me = user();
        Listing active = listingOf(me);
        List<String> hidden = List.of(
                withStatus(listingOf(me), "BLOCKED").getPublicId(),
                withStatus(listingOf(me), "PENDING_VERIFICATION").getPublicId(),
                withStatus(listingOf(me), "DRAFT").getPublicId(),
                withStatus(listingOf(me), "DELETED").getPublicId());

        Map<String, Object> data = dataOf(mockMvc.perform(get("/api/listings").param("size", "100")
                        .header(HttpHeaders.AUTHORIZATION, bearer(me)))
                .andExpect(status().isOk()).andReturn());

        assertThat(publicIdsOf(data)).contains(active.getPublicId()).doesNotContainAnyElementsOf(hidden);
    }

    // ── 도우미 ─────────────────────────────────────────────

    /** 여섯 상태를 하나씩. 등록 시각을 1초씩 벌려 순서를 고정한다. SOLD는 수동 판매. */
    private Map<String, Listing> oneOfEachStatus(User seller) {
        Map<String, Listing> byStatus = new LinkedHashMap<>();
        List<String> statuses = List.of("DRAFT", "PENDING_VERIFICATION", "ACTIVE", "SOLD", "BLOCKED", "DELETED");
        for (int i = 0; i < statuses.size(); i++) {
            String status = statuses.get(i);
            Listing listing = listingAt(seller, T0.plusSeconds(10 - i));
            if ("SOLD".equals(status)) {
                soldAt(listing, "MANUAL", T0.plusSeconds(20));
            } else if (!"ACTIVE".equals(status)) {
                withStatus(listing, status);
            }
            byStatus.put(status, listing);
        }
        return byStatus;
    }

    private void assertMatchesDb(Map<String, Object> item, Listing listing, String status, String soldSource) {
        assertThat(item).containsEntry("publicId", listing.getPublicId())
                .containsEntry("title", "아이폰")
                .containsEntry("price", 950_000)
                .containsEntry("status", status)
                .containsEntry("soldSource", soldSource)
                .containsEntry("viewCount", 0);
        assertThat(longOf(item, "version")).isEqualTo(dbVersion(listing));
        assertThat(instantOf(item, "createdAt")).isEqualTo(dbInstant("created_at", listing));
    }

    private static JwtTokenProvider providerWith(String secret, Duration accessTtl) {
        JwtProperties properties = new JwtProperties();
        properties.setSecret(secret);
        properties.setAccessTtl(accessTtl);
        properties.setRefreshTtl(Duration.ofDays(3));
        return new JwtTokenProvider(properties);
    }
}
