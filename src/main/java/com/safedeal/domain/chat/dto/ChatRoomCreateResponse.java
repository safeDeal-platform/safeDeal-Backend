package com.safedeal.domain.chat.dto;

import com.safedeal.domain.chat.entity.ChatRoom;
import com.safedeal.domain.listing.entity.Listing;
import com.safedeal.domain.listing.entity.ListingStatus;

public record ChatRoomCreateResponse(String roomId, boolean created, ListingStatus status) {

    public static ChatRoomCreateResponse of(ChatRoom room, Listing listing, boolean created) {
        ListingStatus status = listing.isDeleted() ? ListingStatus.DELETED : listing.getStatus();
        return new ChatRoomCreateResponse(room.getPublicId(), created, status);
    }
}
