package com.safedeal.domain.listing.dto;

import com.safedeal.domain.listing.entity.Listing;
import com.safedeal.domain.listing.entity.ListingStatus;
import com.safedeal.domain.listing.entity.SoldSource;

import java.time.Instant;

/**
 * 내 매물 목록 한 줄(GET /api/users/me/listings). 키는 합의한 11개뿐이다(Q8, ML-26).
 *
 * <p>공개 목록({@link ListingSummaryResponse})과 달리 판매자 본인에게만 나가므로 BLOCKED·PENDING 매물도
 * 실제 값을 싣는다(ML-25). 제재 사유·내부 컬럼은 싣지 않는다. {@code thumbnailUrl}·{@code verificationBadge}는
 * 키 자체가 없다(Q4) — null로 내려보내면 프론트가 "값 없음"을 계약으로 오해한다.
 *
 * @param soldSource      판매완료일 때만 MANUAL | PAYMENT, 그 밖과 되돌린 뒤는 null (ML-30)
 * @param version         수정 요청(PATCH)에 그대로 넣는 낙관적 락 버전 (ML-27, ML-28)
 * @param statusChangedAt 상태가 마지막으로 바뀐 시각. 등록 때는 createdAt과 같다 (Q3, ML-32)
 * @param revertibleUntil 수동 판매완료를 되돌릴 수 있는 마감 시각. 되돌릴 수 없으면 null (Q2, ML-36)
 */
public record MyListingSummaryResponse(
        String publicId,
        String title,
        int price,
        ListingStatus status,
        SoldSource soldSource,
        int viewCount,
        long favoriteCount,
        Long version,
        Instant createdAt,
        Instant statusChangedAt,
        Instant revertibleUntil
) {
    public static MyListingSummaryResponse of(Listing listing, long favoriteCount, Instant revertibleUntil) {
        return new MyListingSummaryResponse(
                listing.getPublicId(),
                listing.getTitle(),
                listing.getPrice(),
                listing.getStatus(),
                listing.getSoldSource(),
                listing.getViewCount(),
                favoriteCount,
                listing.getVersion(),
                listing.getCreatedAt(),
                listing.getStatusChangedAt(),
                revertibleUntil);
    }
}
