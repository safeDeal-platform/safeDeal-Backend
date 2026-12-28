package com.safedeal.domain.chat.service;

import com.safedeal.domain.chat.dto.ChatReadResponse;
import com.safedeal.domain.chat.entity.ChatRoom;
import com.safedeal.domain.chat.repository.ChatMessageRepository;
import com.safedeal.domain.chat.repository.ChatRoomRepository;
import com.safedeal.global.exception.BusinessException;
import com.safedeal.global.exception.CommonErrorCode;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

@Service
@RequiredArgsConstructor
public class ChatReadCommandService {

    private final ChatRoomRepository chatRoomRepository;
    private final ChatMessageRepository chatMessageRepository;

    @Transactional
    public ChatReadResponse markAsRead(Long userId, String roomPublicId, Long lastReadMessageId) {
        ChatRoom room = chatRoomRepository
                .findByPublicIdAndParticipant(roomPublicId, userId)
                .orElseThrow(() -> new BusinessException(
                        CommonErrorCode.RESOURCE_NOT_FOUND, "채팅방을 찾을 수 없습니다."));

        if (!chatMessageRepository.existsByIdAndRoomId(lastReadMessageId, room.getId())) {
            throw new BusinessException(CommonErrorCode.INVALID_INPUT, "존재하지 않는 메시지입니다.");
        }

        boolean isBuyer = room.isBuyer(userId);
        Instant now = Instant.now();
        int updated = isBuyer
                ? chatRoomRepository.markBuyerRead(room.getId(), lastReadMessageId, now)
                : chatRoomRepository.markSellerRead(room.getId(), lastReadMessageId, now);

        long responseCursor;
        if (updated > 0) {
            responseCursor = lastReadMessageId;
        } else {
            ChatRoom reloaded = chatRoomRepository.findForReadCursorRecheck(room.getId()).orElseThrow();
            responseCursor = isBuyer
                    ? reloaded.getBuyerLastReadMessageId()
                    : reloaded.getSellerLastReadMessageId();
        }
        return new ChatReadResponse(responseCursor);
    }
}
