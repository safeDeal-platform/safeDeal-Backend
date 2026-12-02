package com.safedeal.domain.listing.repository;

/**
 * 매물 하나의 찜 수. {@link ListingFavoriteRepository#countByListingIds}가 여러 매물을 한 번에 셀 때 쓴다.
 * 찜이 0건인 매물은 결과에 행이 없다.
 */
public record ListingFavoriteCount(Long listingId, long count) {
}
