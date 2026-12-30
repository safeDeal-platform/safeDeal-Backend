package com.safedeal.domain.chat.entity;

import com.safedeal.global.entity.MutableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(
        name = "chat_rooms",
        uniqueConstraints = {
                @UniqueConstraint(name = ChatRoom.UK_PUBLIC_ID, columnNames = "public_id"),
                @UniqueConstraint(name = ChatRoom.UK_BUYER_LISTING,
                        columnNames = {"buyer_id", "listing_id"})
        }
)
public class ChatRoom extends MutableEntity {

    public static final String UK_PUBLIC_ID = "uk_chat_rooms_public_id";
    public static final String UK_BUYER_LISTING = "uk_chat_rooms_buyer_listing";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "public_id", nullable = false, length = 26, updatable = false)
    private String publicId;

    @Column(name = "listing_id", nullable = false, updatable = false)
    private Long listingId;

    @Column(name = "buyer_id", nullable = false, updatable = false)
    private Long buyerId;

    @Column(name = "seller_id", nullable = false, updatable = false)
    private Long sellerId;

    @Column(name = "buyer_hidden_at")
    private Instant buyerHiddenAt;

    @Column(name = "seller_hidden_at")
    private Instant sellerHiddenAt;

    @Column(name = "buyer_last_read_message_id", nullable = false)
    private Long buyerLastReadMessageId = 0L;

    @Column(name = "seller_last_read_message_id", nullable = false)
    private Long sellerLastReadMessageId = 0L;

    private ChatRoom(String publicId, Long listingId, Long buyerId, Long sellerId) {
        this.publicId = publicId;
        this.listingId = listingId;
        this.buyerId = buyerId;
        this.sellerId = sellerId;
        this.buyerLastReadMessageId = 0L;
        this.sellerLastReadMessageId = 0L;
    }

    public static ChatRoom open(String publicId, Long listingId, Long buyerId, Long sellerId) {
        return new ChatRoom(publicId, listingId, buyerId, sellerId);
    }

    public boolean isBuyer(Long userId) {
        return buyerId.equals(userId);
    }

    public boolean isSeller(Long userId) {
        return sellerId.equals(userId);
    }

    public boolean isParticipant(Long userId) {
        return isBuyer(userId) || isSeller(userId);
    }
}
