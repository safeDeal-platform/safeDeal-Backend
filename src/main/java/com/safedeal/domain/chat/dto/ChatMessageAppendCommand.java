package com.safedeal.domain.chat.dto;

public record ChatMessageAppendCommand(String roomId, String content, String clientMessageId) {
}
