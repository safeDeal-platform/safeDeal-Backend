package com.safedeal.domain.listing.service;

import com.safedeal.domain.listing.dto.MyListingSummaryResponse;
import com.safedeal.domain.listing.entity.Listing;
import com.safedeal.domain.listing.entity.ListingStatus;
import com.safedeal.domain.listing.entity.SoldSource;
import com.safedeal.domain.listing.repository.ListingFavoriteCount;
import com.safedeal.domain.listing.repository.ListingFavoriteRepository;
import com.safedeal.domain.listing.repository.ListingRepository;
import com.safedeal.global.exception.BusinessException;
import com.safedeal.global.exception.CommonErrorCode;
import com.safedeal.global.response.Base64CursorCodec;
import com.safedeal.global.response.CursorCodec;
import com.safedeal.global.response.CursorPayload;
import com.safedeal.global.response.CursorResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 내 매물 목록(GET /api/users/me/listings, 케이스 ML-01~45). 판매자 본인의 매물을 상태와 관계없이(DELETED 제외)
 * 등록 최신순으로 보여 준다. 쓰기는 {@link ListingCommandService}가 맡는다.
 *
 * <p>계정 상태(탈퇴·정지)는 보지 않는다 — 찜 목록과 같은 선례로, 유효한 토큰이면 본인 매물을 준다(Q7).
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MyListingQueryService {

    /**
     * 이 목록 전용 정렬 키(Q6). 공개 목록("createdAt,desc")·찜 목록과 겹치지 않아 다른 목록에서 받은 커서를
     * 넣으면 거부된다(ML-14).
     */
    public static final String SORT_KEY = "myListings:createdAt,desc";
    public static final int DEFAULT_SIZE = 20;
    public static final int MAX_SIZE = 100;

    /**
     * 판매자에게 보여 주는 상태이자 status 필터로 받을 수 있는 값(Q1·Q14). DELETED는 없다 — 거부 목록이 아니라
     * 허용 목록으로 둬서, 상태가 새로 생겨도 검토 없이 노출되지 않게 한다(공개 목록과 같은 원칙).
     */
    private static final Set<ListingStatus> VISIBLE_STATUSES = Collections.unmodifiableSet(EnumSet.of(
            ListingStatus.DRAFT, ListingStatus.PENDING_VERIFICATION, ListingStatus.ACTIVE,
            ListingStatus.SOLD, ListingStatus.BLOCKED));

    private final ListingRepository listingRepository;
    private final ListingFavoriteRepository listingFavoriteRepository;
    private final CursorCodec cursorCodec;
    /** revertibleUntil 판정 시각. 되돌리기({@link ListingCommandService})와 같은 빈이어야 경계가 맞는다(ML-36). */
    private final Clock clock;

    /**
     * @param status null이면 DELETED를 뺀 전체. 빈 문자열은 컨트롤러 변환에서 이미 null이 된다(ML-06).
     */
    public CursorResponse<MyListingSummaryResponse> getMyListings(
            Long sellerId, ListingStatus status, String cursor, Integer size) {

        int pageSize = resolveSize(size);
        Set<ListingStatus> statuses = resolveStatuses(status);
        String fingerprint = filterFingerprint(status);

        Instant lastCreatedAt = null;
        Long lastId = null;
        if (cursor != null && !cursor.isBlank()) {
            CursorPayload payload = cursorCodec.decode(cursor);
            if (!SORT_KEY.equals(payload.sort())) {
                throw new BusinessException(CommonErrorCode.INVALID_INPUT, "잘못된 커서입니다.");
            }
            // ACTIVE로 받은 커서를 SOLD에 쓰면 SOLD 쪽 최신 매물이 오류 없이 통째로 빠진다 — 조용히 빠뜨리는
            // 대신 거부한다(ML-15, 공개 목록 선례와 같은 문구).
            if (!fingerprint.equals(payload.filterFingerprint())) {
                throw new BusinessException(CommonErrorCode.INVALID_INPUT,
                        "검색 조건이 바뀌어 이 커서를 사용할 수 없습니다. 첫 페이지부터 다시 조회하세요.");
            }
            lastCreatedAt = payload.lastCreatedAt();
            lastId = payload.lastId();
        }

        List<Listing> rows = listingRepository.findSellerPage(
                sellerId, statuses, lastCreatedAt, lastId, pageSize);
        boolean hasNext = rows.size() > pageSize;
        List<Listing> page = hasNext ? rows.subList(0, pageSize) : rows;

        Map<Long, Long> favoriteCounts = countFavorites(page);
        Instant now = clock.instant();
        List<MyListingSummaryResponse> items = new ArrayList<>(page.size());
        for (Listing row : page) {
            items.add(MyListingSummaryResponse.of(
                    row, favoriteCounts.getOrDefault(row.getId(), 0L), revertibleUntil(row, now)));
        }

        String nextCursor = null;
        if (hasNext) {
            Listing last = page.get(page.size() - 1);
            nextCursor = cursorCodec.encode(new CursorPayload(
                    Base64CursorCodec.VERSION, SORT_KEY,
                    last.getCreatedAt(), last.getId(), fingerprint, now));
        }
        return new CursorResponse<>(items, nextCursor, hasNext);
    }

    /**
     * 수동 판매완료를 되돌릴 수 있는 마감 시각(Q2). 되돌리기 UPDATE의 조건 {@code sold_at > now - 24h}
     * ({@code ListingRepository.restoreManualSoldByOwner})를 같은 기한으로 옮긴 {@code now < soldAt + 24h}다 —
     * 목록에 기한이 보이는 동안은 되돌리기도 성공하고, 정각(soldAt + 24h)부터는 둘 다 막힌다(ML-36).
     * 결제 판매완료(PAYMENT)와 SOLD가 아닌 상태는 언제나 null이다.
     */
    private static Instant revertibleUntil(Listing listing, Instant now) {
        if (listing.getStatus() != ListingStatus.SOLD
                || listing.getSoldSource() != SoldSource.MANUAL
                || listing.getSoldAt() == null) {
            return null;
        }
        Instant until = listing.getSoldAt().plus(ListingCommandService.MANUAL_SOLD_RESTORE_WINDOW);
        return now.isBefore(until) ? until : null;
    }

    /** 페이지 전체의 찜 수를 한 문장으로 센다(ML-41). 빈 페이지면 쿼리를 던지지 않는다. */
    private Map<Long, Long> countFavorites(List<Listing> page) {
        if (page.isEmpty()) {
            return Map.of();
        }
        List<Long> listingIds = page.stream().map(Listing::getId).toList();
        Map<Long, Long> counts = new HashMap<>();
        for (ListingFavoriteCount count : listingFavoriteRepository.countByListingIds(listingIds)) {
            counts.put(count.listingId(), count.count());
        }
        return counts;
    }

    /** DELETED는 enum 값으로는 바르지만 이 목록에서는 받지 않는다(Q1, ML-04). 문구는 형변환 실패(ML-05)와 같게 둔다. */
    private static Set<ListingStatus> resolveStatuses(ListingStatus status) {
        if (status == null) {
            return VISIBLE_STATUSES;
        }
        if (!VISIBLE_STATUSES.contains(status)) {
            throw new BusinessException(CommonErrorCode.INVALID_INPUT,
                    "'status' 파라미터의 값 '%s'이(가) 올바르지 않습니다.".formatted(status.name()));
        }
        return EnumSet.of(status);
    }

    /**
     * 커서에 싣는 필터 지문. 조건이 status 하나뿐이고 값이 enum이라 해시하지 않고 이름을 그대로 쓴다(필터 없음은 "").
     * 커서는 비밀이 아니다 — 지문은 "필터를 바꾸며 커서를 초기화하지 않은" 실수를 드러내는 장치다.
     */
    private static String filterFingerprint(ListingStatus status) {
        return status == null ? "" : status.name();
    }

    private static int resolveSize(Integer size) {
        if (size == null) {
            return DEFAULT_SIZE;
        }
        if (size <= 0 || size > MAX_SIZE) {
            throw new BusinessException(
                    CommonErrorCode.INVALID_INPUT, "size는 1 이상 %d 이하여야 합니다.".formatted(MAX_SIZE));
        }
        return size;
    }
}
