package com.safedeal.domain.listing.controller;

import com.safedeal.domain.listing.entity.Listing;
import com.safedeal.domain.user.entity.User;
import com.safedeal.global.response.CursorPayload;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * GET /api/users/me/listings — 정렬·페이지·커서·size·동시 변경·문장 수 (ML-07~19, 37~39, 41).
 */
class MyListingPagingApiTest extends MyListingApiSupport {

    // ── 페이지 ────────────────────────────────────────────

    @Test
    @DisplayName("ML-07 ML-08 25건을 size 없이 보면 20건·hasNext=true, 다음 페이지는 나머지 5건·끝 — 합치면 25건, 중복·누락 없음")
    void defaultSizeAndNextPage() throws Exception {
        User me = user();
        List<String> expected = listingsNewestFirst(me, 25);

        Map<String, Object> first = myListings(me);
        assertThat(itemsOf(first)).hasSize(20);
        assertThat(first.get("hasNext")).isEqualTo(true);
        assertThat(first.get("nextCursor")).isInstanceOf(String.class);

        Map<String, Object> second = myListings(mine(me).param("cursor", (String) first.get("nextCursor")));
        assertThat(itemsOf(second)).hasSize(5);
        assertThat(second.get("hasNext")).isEqualTo(false);
        assertThat(second).containsEntry("nextCursor", null);

        List<Object> all = new ArrayList<>(publicIdsOf(first));
        all.addAll(publicIdsOf(second));
        assertThat(all).containsExactlyElementsOf(expected);
    }

    @Test
    @DisplayName("ML-09 매물이 0건이면 items=[], hasNext=false, nextCursor=null")
    void emptyList() throws Exception {
        Map<String, Object> data = myListings(user());

        assertThat(itemsOf(data)).isEmpty();
        assertThat(data.get("hasNext")).isEqualTo(false);
        assertThat(data).containsEntry("nextCursor", null);
    }

    @Test
    @DisplayName("ML-10 딱 20건이면 20건·hasNext=false·nextCursor=null")
    void exactlyOnePage() throws Exception {
        User me = user();
        listingsNewestFirst(me, 20);

        Map<String, Object> data = myListings(me);

        assertThat(itemsOf(data)).hasSize(20);
        assertThat(data.get("hasNext")).isEqualTo(false);
        assertThat(data).containsEntry("nextCursor", null);
    }

    @Test
    @DisplayName("ML-11 created_at이 같은 3건을 size=2로 넘기면 id 큰 순으로 이어지고 중복·누락이 없다")
    void sameCreatedAtPagesById() throws Exception {
        User me = user();
        Listing a = listingAt(me, T0);
        Listing b = listingAt(me, T0);
        Listing c = listingAt(me, T0);

        Map<String, Object> first = myListings(mine(me).param("size", "2"));
        Map<String, Object> second = myListings(mine(me).param("size", "2")
                .param("cursor", (String) first.get("nextCursor")));

        assertThat(publicIdsOf(first)).containsExactly(c.getPublicId(), b.getPublicId());
        assertThat(publicIdsOf(second)).containsExactly(a.getPublicId());
    }

    @Test
    @DisplayName("ML-12 상태가 섞여도 상태별로 묶지 않고 등록 최신순 그대로 나온다")
    void mixedStatusesKeepCreatedAtOrder() throws Exception {
        User me = user();
        Listing active1 = listingAt(me, T0.plusSeconds(4));
        Listing sold = soldAt(listingAt(me, T0.plusSeconds(3)), "MANUAL", T0.plusSeconds(10));
        Listing active2 = listingAt(me, T0.plusSeconds(2));
        Listing blocked = withStatus(listingAt(me, T0.plusSeconds(1)), "BLOCKED");

        assertThat(publicIdsOf(myListings(me))).containsExactly(
                active1.getPublicId(), sold.getPublicId(), active2.getPublicId(), blocked.getPublicId());
    }

    // ── 커서 ──────────────────────────────────────────────

    @ParameterizedTest(name = "ML-13 cursor={0}")
    @ValueSource(strings = {
            "!!!not-base64!!!",
            "eyJ2ZXJzaW9uIjox",   // {"version":1  (닫히지 않은 JSON)
            "bnVsbA"})            // null
    @DisplayName("ML-13 깨진 커서(Base64 아님·깨진 JSON·null)는 400 C001이고 500이 아니다")
    void malformedCursorIsRejected(String cursor) throws Exception {
        User me = user();
        listingOf(me);

        expectInvalid(mine(me).param("cursor", cursor));
    }

    @Test
    @DisplayName("ML-13 진짜 커서에서 버전만 2로, 또는 lastId만 비운 커서는 400 C001이고 500이 아니다")
    void realCursorWithOneFieldChangedIsRejected() throws Exception {
        User me = user();
        listingAt(me, T0.plusSeconds(2));
        listingAt(me, T0.plusSeconds(1));
        CursorPayload real = cursorCodec.decode((String) myListings(mine(me).param("size", "1")).get("nextCursor"));

        // 나머지(sort·지문·위치)는 진짜 값 그대로 두고 한 칸만 바꾼다 — 그 한 칸 때문에 거부되는지 본다.
        String version2 = cursorCodec.encode(new CursorPayload(2, real.sort(),
                real.lastCreatedAt(), real.lastId(), real.filterFingerprint(), real.issuedAt()));
        String noLastId = cursorCodec.encode(new CursorPayload(real.version(), real.sort(),
                real.lastCreatedAt(), null, real.filterFingerprint(), real.issuedAt()));

        expectInvalid(mine(me).param("cursor", version2));
        expectInvalid(mine(me).param("cursor", noLastId));
    }

    @Test
    @DisplayName("ML-14 공개 목록 GET /api/listings에서 받은 커서는 400 C001 '잘못된 커서입니다.'")
    void publicListCursorIsRejected() throws Exception {
        User me = user();
        listingOf(me);
        listingOf(me);
        Map<String, Object> publicPage = dataOf(mockMvc.perform(get("/api/listings").param("size", "1"))
                .andExpect(status().isOk()).andReturn());
        String publicCursor = (String) publicPage.get("nextCursor");
        assertThat(publicCursor).as("공개 목록 커서가 있어야 검증이 의미 있다").isNotNull();

        // 정렬 키가 다른 커서 — 공개 목록 선례(ListingQueryService)와 같은 문구.
        expectInvalid(mine(me).param("cursor", publicCursor))
                .andExpect(jsonPath("$.error.message").value("잘못된 커서입니다."));
    }

    @Test
    @DisplayName("ML-15 status=ACTIVE로 받은 커서를 status=SOLD나 필터 없음에 쓰면 400 C001 '...조건이 바뀌어...'")
    void cursorFromOtherFilterIsRejected() throws Exception {
        User me = user();
        listingAt(me, T0.plusSeconds(4));
        listingAt(me, T0.plusSeconds(3));
        soldAt(listingAt(me, T0.plusSeconds(2)), "MANUAL", T0.plusSeconds(10));
        soldAt(listingAt(me, T0.plusSeconds(1)), "MANUAL", T0.plusSeconds(10));
        String activeCursor = (String) myListings(mine(me).param("status", "ACTIVE").param("size", "1"))
                .get("nextCursor");
        assertThat(activeCursor).isNotNull();

        // 필터 지문이 다른 커서 — 공개 목록 선례 원문은
        // "검색 조건이 바뀌어 이 커서를 사용할 수 없습니다. 첫 페이지부터 다시 조회하세요."
        expectInvalid(mine(me).param("status", "SOLD").param("cursor", activeCursor))
                .andExpect(jsonPath("$.error.message", containsString("조건이 바뀌어")));
        expectInvalid(mine(me).param("cursor", activeCursor))
                .andExpect(jsonPath("$.error.message", containsString("조건이 바뀌어")));
    }

    @Test
    @DisplayName("ML-16 남의 매물 id·등록 시각을 넣어 만든 커서로도 200이고 본인 매물만 나온다")
    void craftedCursorWithOthersListingReturnsOnlyOwn() throws Exception {
        User me = user();
        User other = user();
        listingAt(me, T0.plusSeconds(5));
        listingAt(me, T0.plusSeconds(4));
        Listing mine2 = listingAt(me, T0.plusSeconds(2));
        Listing mine1 = listingAt(me, T0.plusSeconds(1));
        // 지은(other)의 매물: 커서와 같은 시각이면서 id가 더 작은 것(먼저 만듦), 커서 자리, 더 옛 시각.
        // 판매자 조건이 빠지면 앞의 것과 마지막 것이 결과에 섞인다.
        listingAt(other, T0.plusSeconds(3));
        Listing others = listingAt(other, T0.plusSeconds(3));
        listingAt(other, T0);

        // 진짜 커서에서 정렬 키·필터 지문은 그대로 두고 위치만 남의 매물로 바꾼다.
        CursorPayload real = cursorCodec.decode((String) myListings(mine(me).param("size", "1")).get("nextCursor"));
        String crafted = cursorCodec.encode(new CursorPayload(real.version(), real.sort(),
                dbInstant("created_at", others), others.getId(), real.filterFingerprint(), real.issuedAt()));

        Map<String, Object> data = myListings(mine(me).param("cursor", crafted));

        assertThat(publicIdsOf(data)).containsExactly(mine2.getPublicId(), mine1.getPublicId());
    }

    // ── size ──────────────────────────────────────────────

    @Test
    @DisplayName("ML-17 size=1이면 1건, size=100이면 101건 중 100건·hasNext=true")
    void sizeBoundariesAreAccepted() throws Exception {
        User me = user();
        listingsNewestFirst(me, 101);

        Map<String, Object> one = myListings(mine(me).param("size", "1"));
        Map<String, Object> hundred = myListings(mine(me).param("size", "100"));

        assertThat(itemsOf(one)).hasSize(1);
        assertThat(itemsOf(hundred)).hasSize(100);
        assertThat(hundred.get("hasNext")).isEqualTo(true);
    }

    @ParameterizedTest(name = "ML-18 size={0}")
    @ValueSource(strings = {"0", "-1", "101"})
    @DisplayName("ML-18 size가 1..100 밖이면 400 C001 'size는 1 이상 100 이하여야 합니다.'")
    void sizeOutOfRangeIsRejected(String size) throws Exception {
        expectInvalid(mine(user()).param("size", size))
                .andExpect(jsonPath("$.error.message").value("size는 1 이상 100 이하여야 합니다."));
    }

    @Test
    @DisplayName("ML-19 size=abc는 400 C001이고 파라미터 이름과 값을 알려 준다")
    void nonNumericSizeIsRejected() throws Exception {
        expectInvalid(mine(user()).param("size", "abc"))
                .andExpect(jsonPath("$.error.message").value("'size' 파라미터의 값 'abc'이(가) 올바르지 않습니다."));
    }

    // ── 넘기는 사이 바뀜 ───────────────────────────────────

    @Test
    @DisplayName("ML-37 첫 페이지 항목이 그 사이 SOLD가 돼도 (필터 없음) 다음 페이지에 중복·누락이 없다")
    void pageOneItemSoldMeanwhile() throws Exception {
        User me = user();
        List<String> expected = listingsNewestFirst(me, 4);
        Map<String, Object> first = myListings(mine(me).param("size", "2"));

        sql("UPDATE listings SET status = 'SOLD', sold_source = 'MANUAL', sold_at = NOW(6) WHERE public_id = ?",
                expected.get(1));
        Map<String, Object> second = myListings(mine(me).param("size", "2")
                .param("cursor", (String) first.get("nextCursor")));

        List<Object> all = new ArrayList<>(publicIdsOf(first));
        all.addAll(publicIdsOf(second));
        assertThat(all).containsExactlyElementsOf(expected);
    }

    @Test
    @DisplayName("ML-38 status=ACTIVE로 넘기는 중 둘째 페이지 항목이 SOLD가 되면 그 항목만 빠지고 오류는 없다")
    void pageTwoItemSoldMeanwhileUnderActiveFilter() throws Exception {
        User me = user();
        List<String> ids = listingsNewestFirst(me, 4);
        Map<String, Object> first = myListings(mine(me).param("status", "ACTIVE").param("size", "2"));

        sql("UPDATE listings SET status = 'SOLD', sold_source = 'MANUAL', sold_at = NOW(6) WHERE public_id = ?",
                ids.get(2));
        Map<String, Object> second = myListings(mine(me).param("status", "ACTIVE").param("size", "2")
                .param("cursor", (String) first.get("nextCursor")));

        assertThat(publicIdsOf(first)).containsExactly(ids.get(0), ids.get(1));
        assertThat(publicIdsOf(second)).containsExactly(ids.get(3));
        assertThat(second.get("hasNext")).isEqualTo(false);
    }

    @Test
    @DisplayName("ML-39 첫 페이지 뒤 새로 등록한 매물은 둘째 페이지에 끼지 않고, 새 첫 페이지 맨 앞에 나온다")
    void newListingAfterFirstPage() throws Exception {
        User me = user();
        List<String> ids = listingsNewestFirst(me, 3);
        Map<String, Object> first = myListings(mine(me).param("size", "2"));

        Listing fresh = listingOf(me);   // 등록 시각 = 지금 → T0 기반 기존 매물보다 최신
        Map<String, Object> second = myListings(mine(me).param("size", "2")
                .param("cursor", (String) first.get("nextCursor")));
        Map<String, Object> restart = myListings(mine(me).param("size", "2"));

        assertThat(publicIdsOf(second)).containsExactly(ids.get(2));
        assertThat(publicIdsOf(restart)).containsExactly(fresh.getPublicId(), ids.get(0));
    }

    // ── 성능 ──────────────────────────────────────────────

    @Test
    @DisplayName("ML-41 ML-33 찜이 달린 20건을 봐도 JDBC 문장 수는 1건일 때와 같다 (페이지 1번 + 찜 수 일괄, 항목별 쿼리 없음)")
    void statementCountDoesNotGrowWithItems() throws Exception {
        // 한계: Hibernate(JPA·JPQL·네이티브 쿼리)를 거친 문장만 센다. 구현이 요청 안에서 JdbcTemplate으로 직접 SQL을
        // 던지면 그 문장은 숫자에 잡히지 않으므로, 이 테스트만으로 "항목별 쿼리 없음"이 보장되지는 않는다(리뷰로 확인).
        User one = user();
        favorite(user().getId(), listingOf(one));
        User twenty = user();
        User fan = user();
        for (String publicId : listingsNewestFirst(twenty, 20)) {
            sql("INSERT INTO listing_favorites (user_id, listing_id, notify_base_price, created_at, updated_at) "
                    + "SELECT ?, id, price, NOW(6), NOW(6) FROM listings WHERE public_id = ?", fan.getId(), publicId);
        }

        long forOne = hibernateStatementsDuring(() -> assertThat(itemsOf(myListings(one))).hasSize(1));
        long forTwenty = hibernateStatementsDuring(() -> assertThat(itemsOf(myListings(twenty))).hasSize(20));

        assertThat(forTwenty).as("항목 수에 따라 문장 수가 늘면 항목별 쿼리(N+1)가 생긴 것").isEqualTo(forOne);
        assertThat(forTwenty).as("페이지 조회 1 + 찜 수 일괄 1을 넘지 않는다").isBetween(1L, 2L);
    }

    // ── 도우미 ─────────────────────────────────────────────

    /** n건을 1초 간격으로 만들고, 기대 순서(최신순) publicId를 돌려준다. */
    private List<String> listingsNewestFirst(User seller, int n) {
        List<String> newestFirst = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            newestFirst.add(0, listingAt(seller, T0.plusSeconds(i)).getPublicId());
        }
        return newestFirst;
    }
}
