package com.safedeal.domain.chat.repository;

import com.safedeal.domain.chat.entity.ChatRoom;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Optional;

public interface ChatRoomRepository extends JpaRepository<ChatRoom, Long> {

    Optional<ChatRoom> findByBuyerIdAndListingId(Long buyerId, Long listingId);

    @Query("select r from ChatRoom r where r.publicId = :publicId "
            + "and (r.buyerId = :userId or r.sellerId = :userId)")
    Optional<ChatRoom> findByPublicIdAndParticipant(
            @Param("publicId") String publicId, @Param("userId") Long userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ChatRoom r set r.buyerHiddenAt = null, r.updatedAt = :now "
            + "where r.id = :roomId and r.buyerHiddenAt is not null")
    int rejoinAsBuyer(@Param("roomId") Long roomId, @Param("now") Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ChatRoom r set r.buyerLastReadMessageId = :messageId, r.updatedAt = :now "
            + "where r.id = :roomId and r.buyerLastReadMessageId < :messageId")
    int markBuyerRead(@Param("roomId") Long roomId, @Param("messageId") Long messageId,
            @Param("now") Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ChatRoom r set r.sellerLastReadMessageId = :messageId, r.updatedAt = :now "
            + "where r.id = :roomId and r.sellerLastReadMessageId < :messageId")
    int markSellerRead(@Param("roomId") Long roomId, @Param("messageId") Long messageId,
            @Param("now") Instant now);

    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select r from ChatRoom r where r.id = :id")
    Optional<ChatRoom> findForReadCursorRecheck(@Param("id") Long id);
}
