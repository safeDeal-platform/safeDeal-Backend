package com.safedeal.domain.listing.controller;

import com.safedeal.domain.listing.entity.Listing;
import com.safedeal.domain.user.entity.User;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * GET /api/users/me/listings — 상태 전이 뒤에 목록이 보여 주는 값
 * (version·soldSource·statusChangedAt·revertibleUntil·시각 형식, ML-27 28 30 32 36 40 44).
 *
 * <p>되돌리기 기한 경계(ML-36)는 {@code MutableClock}으로 시각을 고정한다(신고 도메인 Clock 선례, PR #52).
 */
class MyListingStateApiTest extends MyListingApiSupport {

    /** 수동 판매완료 되돌리기 기한(ListingCommandService.MANUAL_SOLD_RESTORE_WINDOW). */
    private static final Duration RESTORE_WINDOW = Duration.ofHours(24);

    /** 실제 시각과 멀리 떨어진 기준 — 서비스가 시계 대신 Instant.now()를 쓰면 경계 테스트가 바로 드러난다. */
    private static final Instant SOLD = Instant.parse("2026-03-01T00:00:00Z");

    // ── version ──────────────────────────────────────────

    @Test
    @DisplayName("ML-27 판매완료(MARK_SOLD) 뒤 목록의 version은 1 오른다")
    void versionIncreasesAfterMarkSold() throws Exception {
        User me = user();
        Listing listing = listingOf(me);
        long before = longOf(itemsOf(myListings(me)).get(0), "version");

        changeStatus(me, listing, "MARK_SOLD").andExpect(status().isOk());

        assertThat(longOf(itemsOf(myListings(me)).get(0), "version")).isEqualTo(before + 1);
    }

    @Test
    @DisplayName("ML-28 (이슈 #34) 검증 대기(PENDING) 매물의 version을 목록에서 얻어 수정하면 200, 같은 옛 version으로 또 보내면 409 C009")
    void pendingListingEditableWithVersionFromMyList() throws Exception {
        User me = user();
        String publicId = pendingListingOf(me).getPublicId();

        Map<String, Object> item = itemsOf(myListings(mine(me).param("status", "PENDING_VERIFICATION"))).get(0);
        assertThat(item).containsEntry("publicId", publicId);
        long version = longOf(item, "version");

        update(me, publicId, "고친 제목", version).andExpect(status().isOk());
        update(me, publicId, "또 고친 제목", version)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("C009"));
    }

    @Test
    @DisplayName("ML-40 목록에서 받은 version으로 한 번 수정한 뒤 그 옛 version으로 다시 수정하면 409 C009, 목록은 새 version·새 제목")
    void staleVersionFromMyListConflicts() throws Exception {
        User me = user();
        Listing listing = listingOf(me);
        long version = longOf(itemsOf(myListings(me)).get(0), "version");

        update(me, listing.getPublicId(), "다른 탭에서 고침", version).andExpect(status().isOk());
        update(me, listing.getPublicId(), "옛 화면에서 고침", version)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("C009"));

        Map<String, Object> item = itemsOf(myListings(me)).get(0);
        assertThat(item).containsEntry("title", "다른 탭에서 고침");
        assertThat(longOf(item, "version")).isEqualTo(version + 1);
    }

    // ── soldSource ───────────────────────────────────────

    @Test
    @DisplayName("ML-30 soldSource는 수동 판매 MANUAL, 결제 판매 PAYMENT, 그 밖 null이고 되돌리면 다시 null")
    void soldSourceByHowItWasSold() throws Exception {
        User me = user();
        Listing manual = listingAt(me, T0.plusSeconds(3));
        Listing payment = soldAt(listingAt(me, T0.plusSeconds(2)), "PAYMENT", T0.plusSeconds(10));
        Listing active = listingAt(me, T0.plusSeconds(1));
        changeStatus(me, manual, "MARK_SOLD").andExpect(status().isOk());

        Map<String, Object> data = myListings(me);
        assertThat(itemOf(data, manual)).containsEntry("soldSource", "MANUAL");
        assertThat(itemOf(data, payment)).containsEntry("soldSource", "PAYMENT");
        assertThat(itemOf(data, active)).containsEntry("soldSource", null);

        changeStatus(me, manual, "RESTORE_MANUAL_SOLD").andExpect(status().isOk());
        assertThat(itemOf(myListings(me), manual))
                .containsEntry("status", "ACTIVE")
                .containsEntry("soldSource", null);
    }

    // ── statusChangedAt (Q3) ─────────────────────────────

    @Test
    @DisplayName("ML-32 statusChangedAt은 등록 때 createdAt과 같고, 판매완료·되돌리기·삭제 때마다 그때의 시계 값으로 바뀐다")
    void statusChangedAtFollowsTransitions() throws Exception {
        // 전제: 판매완료·되돌리기·삭제가 모두 주입된 Clock(테스트에서는 MutableClock)으로 처리 시각을 정한다.
        User me = user();
        Listing listing = listingOf(me);

        Map<String, Object> registered = itemsOf(myListings(me)).get(0);
        assertThat(instantOf(registered, "statusChangedAt")).isEqualTo(instantOf(registered, "createdAt"));

        clock.advance(Duration.ofMinutes(1));
        changeStatus(me, listing, "MARK_SOLD").andExpect(status().isOk());
        assertThat(instantOf(itemsOf(myListings(me)).get(0), "statusChangedAt")).isEqualTo(clock.instant());

        clock.advance(Duration.ofMinutes(1));
        changeStatus(me, listing, "RESTORE_MANUAL_SOLD").andExpect(status().isOk());
        assertThat(instantOf(itemsOf(myListings(me)).get(0), "statusChangedAt")).isEqualTo(clock.instant());

        clock.advance(Duration.ofMinutes(1));
        mockMvc.perform(delete("/api/listings/" + listing.getPublicId())
                        .header(HttpHeaders.AUTHORIZATION, bearer(me)))
                .andExpect(status().isOk());
        assertThat(dbInstant("status_changed_at", listing)).isEqualTo(clock.instant());
    }

    // ── revertibleUntil (Q2) ─────────────────────────────

    @Test
    @DisplayName("ML-36 수동 판매 후 기한 1초 전이면 revertibleUntil = soldAt+24h이고 되돌리기도 된다")
    void revertibleJustBeforeDeadline() throws Exception {
        User me = user();
        Listing listing = soldAt(listingOf(me), "MANUAL", SOLD);
        clock.set(SOLD.plus(RESTORE_WINDOW).minusSeconds(1));

        Map<String, Object> item = itemsOf(myListings(me)).get(0);
        assertThat(instantOf(item, "revertibleUntil")).isEqualTo(SOLD.plus(RESTORE_WINDOW));

        changeStatus(me, listing, "RESTORE_MANUAL_SOLD").andExpect(status().isOk());
    }

    @Test
    @DisplayName("ML-36 정확히 soldAt+24h가 되면 revertibleUntil=null이고 되돌리기는 409")
    void notRevertibleAtDeadline() throws Exception {
        User me = user();
        Listing listing = soldAt(listingOf(me), "MANUAL", SOLD);
        clock.set(SOLD.plus(RESTORE_WINDOW));

        assertThat(itemsOf(myListings(me)).get(0)).containsEntry("revertibleUntil", null);

        changeStatus(me, listing, "RESTORE_MANUAL_SOLD").andExpect(status().isConflict());
    }

    @Test
    @DisplayName("ML-36 결제로 팔린 매물은 기한 안이어도 revertibleUntil=null")
    void paymentSoldIsNeverRevertible() throws Exception {
        User me = user();
        soldAt(listingOf(me), "PAYMENT", SOLD);
        clock.set(SOLD.plusSeconds(60));

        assertThat(itemsOf(myListings(me)).get(0)).containsEntry("revertibleUntil", null);
    }

    @ParameterizedTest(name = "ML-36 status={0}")
    @ValueSource(strings = {"DRAFT", "PENDING_VERIFICATION", "ACTIVE", "BLOCKED"})
    @DisplayName("ML-36 SOLD가 아닌 상태는 revertibleUntil=null")
    void nonSoldIsNeverRevertible(String status) throws Exception {
        User me = user();
        withStatus(listingOf(me), status);

        assertThat(itemsOf(myListings(me)).get(0))
                .containsEntry("status", status)
                .containsEntry("revertibleUntil", null);
    }

    // ── 시각 형식 ─────────────────────────────────────────

    @Test
    @DisplayName("ML-44 createdAt·statusChangedAt·revertibleUntil은 Z로 끝나는 ISO-8601 UTC 문자열이다")
    void timestampsAreIsoUtc() throws Exception {
        User me = user();
        soldAt(listingOf(me), "MANUAL", SOLD);
        clock.set(SOLD.plusSeconds(60));

        Map<String, Object> item = itemsOf(myListings(me)).get(0);

        for (String key : new String[]{"createdAt", "statusChangedAt", "revertibleUntil"}) {
            assertThat(item.get(key)).as(key).isInstanceOf(String.class);
            assertThat((String) item.get(key)).as(key)
                    .matches("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?Z");
        }
        assertThat(item).containsEntry("revertibleUntil", "2026-03-02T00:00:00Z");
    }
}
