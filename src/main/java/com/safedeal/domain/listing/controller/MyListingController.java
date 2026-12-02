package com.safedeal.domain.listing.controller;

import com.safedeal.domain.listing.dto.MyListingSummaryResponse;
import com.safedeal.domain.listing.entity.ListingStatus;
import com.safedeal.domain.listing.service.MyListingQueryService;
import com.safedeal.global.response.ApiResponse;
import com.safedeal.global.response.CursorResponse;
import com.safedeal.global.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 내 매물 목록. 경로 루트가 {@code /api/users/me}라 {@link ListingController}와 따로 둔다(Q13, 찜 목록 선례).
 * 인증이 필요하다 — 시큐리티 공개 경로에 없으므로 토큰이 없으면 401이다(ML-20).
 */
@RestController
@RequiredArgsConstructor
public class MyListingController {

    private final MyListingQueryService myListingQueryService;

    /**
     * 판매자는 항상 토큰의 본인이다 — sellerId 같은 파라미터는 받지 않는다(ML-21).
     *
     * <p>status는 enum으로 바로 받는다. 대소문자가 다르거나 없는 값이면 형변환 실패로 400 C001이 되고(ML-05),
     * 빈 값은 null이 되어 생략과 같다(ML-06). 캐시 금지(no-store)는 Spring Security 기본 헤더가 붙인다(ML-45).
     */
    @GetMapping("/api/users/me/listings")
    public ApiResponse<CursorResponse<MyListingSummaryResponse>> getMyListings(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(required = false) ListingStatus status,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer size) {
        return ApiResponse.success(
                myListingQueryService.getMyListings(user.userId(), status, cursor, size));
    }
}
