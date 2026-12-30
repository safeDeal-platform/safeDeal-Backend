package com.safedeal.domain.chat.dto;

import com.safedeal.domain.chat.entity.ChatMessage;

import java.time.Instant;

public record ChatMessageAppendResult(
        Long messageId,
        String roomId,
        Long senderId,
        String content,
        String clientMessageId,
        Instant createdAt
) {

    public static ChatMessageAppendResult of(ChatMessage message, String roomPublicId) {
        return new ChatMessageAppendResult(
                message.getId(), roomPublicId, message.getSenderId(),
                message.getContent(), message.getClientMessageId(), message.getCreatedAt());
    }
}
