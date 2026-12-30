package com.safedeal.domain.chat.service;

import com.safedeal.domain.chat.dto.ChatRoomCreateRequest;
import com.safedeal.domain.chat.dto.ChatRoomCreateResponse;
import com.safedeal.domain.chat.entity.ChatRoom;
import com.safedeal.domain.chat.repository.ChatRoomRepository;
import com.safedeal.domain.listing.entity.Listing;
import com.safedeal.domain.listing.repository.ListingRepository;
import com.safedeal.global.exception.BusinessException;
import com.safedeal.global.exception.CommonErrorCode;
import com.safedeal.global.util.PublicIdGenerator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

@Service
@RequiredArgsConstructor
public class ChatRoomCreator {

    private final ChatRoomRepository chatRoomRepository;
    private final ListingRepository listingRepository;
    private final PublicIdGenerator publicIdGenerator;

    @Transactional
    public ChatRoomCreateResponse open(Long buyerId, ChatRoomCreateRequest request) {
        Listing listing = listingRepository.findByPublicIdIncludingDeleted(request.listingId())
                .orElseThrow(() -> new BusinessException(
                        CommonErrorCode.RESOURCE_NOT_FOUND, "매물을 찾을 수 없습니다."));

        ChatRoom existing = chatRoomRepository
                .findByBuyerIdAndListingId(buyerId, listing.getId())
                .orElse(null);
        if (existing != null) {
            if (existing.getBuyerHiddenAt() != null) {
                chatRoomRepository.rejoinAsBuyer(existing.getId(), Instant.now());
            }
            return ChatRoomCreateResponse.of(existing, listing, false);
        }

        if (listing.isOwnedBy(buyerId)) {
            throw new BusinessException(
                    CommonErrorCode.INVALID_INPUT, "본인 매물에는 채팅방을 만들 수 없습니다.");
        }
        if (!listing.isListable()) {
            throw new BusinessException(
                    CommonErrorCode.RESOURCE_NOT_FOUND, "채팅방을 만들 수 없는 매물입니다.");
        }

        ChatRoom room = chatRoomRepository.save(ChatRoom.open(
                publicIdGenerator.generate(), listing.getId(), buyerId, listing.getSellerId()));
        return ChatRoomCreateResponse.of(room, listing, true);
    }
}
