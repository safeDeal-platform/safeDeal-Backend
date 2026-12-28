package com.safedeal.domain.chat.service;

import com.safedeal.domain.chat.dto.ChatMessageAppendCommand;
import com.safedeal.domain.chat.dto.ChatMessageAppendResult;
import com.safedeal.domain.chat.entity.ChatMessage;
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
public class ChatMessageAppender {

    private final ChatMessageRepository chatMessageRepository;
    private final ChatRoomRepository chatRoomRepository;

    @Transactional
    public ChatMessageAppendResult append(Long senderId, ChatMessageAppendCommand command) {
        ChatRoom room = chatRoomRepository
                .findByPublicIdAndParticipant(command.roomId(), senderId)
                .orElseThrow(() -> new BusinessException(
                        CommonErrorCode.RESOURCE_NOT_FOUND, "채팅방을 찾을 수 없습니다."));

        ChatMessage existing = chatMessageRepository
                .findByRoomIdAndClientMessageId(room.getId(), command.clientMessageId())
                .orElse(null);
        if (existing != null) {
            return ChatMessageAppendResult.of(existing, room.getPublicId());
        }

        ChatMessage saved = chatMessageRepository.save(
                ChatMessage.write(room.getId(), senderId, command.content(), command.clientMessageId()));

        advanceSenderCursor(room, senderId, saved.getId());

        return ChatMessageAppendResult.of(saved, room.getPublicId());
    }

    private void advanceSenderCursor(ChatRoom room, Long senderId, Long messageId) {
        Instant now = Instant.now();
        if (room.isBuyer(senderId)) {
            chatRoomRepository.markBuyerRead(room.getId(), messageId, now);
        } else {
            chatRoomRepository.markSellerRead(room.getId(), messageId, now);
        }
    }
}
