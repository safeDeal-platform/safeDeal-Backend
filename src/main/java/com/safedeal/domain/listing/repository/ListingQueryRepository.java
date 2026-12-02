package com.safedeal.domain.listing.repository;

import com.safedeal.domain.listing.entity.Listing;
import com.safedeal.domain.listing.entity.ListingStatus;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

public interface ListingQueryRepository {

    /**
     * 공개 목록 조회. {@code size + 1}건을 돌려주므로 호출측이 초과분 유무로 hasNext를 판정하고
     * 잘라낸다.
     */
    List<Listing> findPublicPage(ListingSearchCondition condition);

    /**
     * 판매자 본인의 매물 목록(GET /api/users/me/listings). 삭제된 행은 빼고, {@code statuses} 안의 상태만
     * 등록 최신순(created_at DESC, id DESC)으로 {@code size + 1}건 돌려준다.
     *
     * @param lastCreatedAt 커서 위치. {@code lastId}와 함께 null이면 첫 페이지다.
     */
    List<Listing> findSellerPage(Long sellerId, Collection<ListingStatus> statuses,
                                 Instant lastCreatedAt, Long lastId, int size);
}
