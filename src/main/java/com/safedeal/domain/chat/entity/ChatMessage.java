package com.safedeal.domain.chat.entity;

import com.safedeal.global.entity.CreatedEntity;
import com.safedeal.global.exception.BusinessException;
import com.safedeal.global.exception.CommonErrorCode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(
        name = "chat_messages",
        uniqueConstraints = {
                @UniqueConstraint(name = ChatMessage.UK_ROOM_CLIENT_MSG,
                        columnNames = {"room_id", "client_message_id"})
        },
        indexes = {
                @Index(name = "idx_chat_messages_room_id", columnList = "room_id, id")
        }
)
public class ChatMessage extends CreatedEntity {

    public static final String UK_ROOM_CLIENT_MSG = "uk_chat_messages_room_client_msg";

    public static final int MAX_CONTENT_LENGTH = 1_000;

    public static final int MAX_CLIENT_MESSAGE_ID_LENGTH = 64;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "room_id", nullable = false, updatable = false)
    private Long roomId;

    @Column(name = "sender_id", nullable = false, updatable = false)
    private Long senderId;

    @Column(nullable = false, length = MAX_CONTENT_LENGTH, updatable = false)
    private String content;

    @Column(name = "client_message_id", nullable = false, length = MAX_CLIENT_MESSAGE_ID_LENGTH,
            updatable = false)
    private String clientMessageId;

    private ChatMessage(Long roomId, Long senderId, String content, String clientMessageId) {
        this.roomId = roomId;
        this.senderId = senderId;
        this.content = content;
        this.clientMessageId = clientMessageId;
    }

    public static ChatMessage write(Long roomId, Long senderId, String content, String clientMessageId) {
        if (roomId == null || senderId == null) {
            throw new IllegalArgumentException("roomId와 senderId는 필수입니다");
        }
        if (clientMessageId == null || clientMessageId.isBlank()) {
            throw new BusinessException(CommonErrorCode.INVALID_INPUT, "clientMessageId는 필수입니다.");
        }
        if (clientMessageId.length() > MAX_CLIENT_MESSAGE_ID_LENGTH) {
            throw new BusinessException(CommonErrorCode.INVALID_INPUT,
                    "clientMessageId는 %d자 이하여야 합니다.".formatted(MAX_CLIENT_MESSAGE_ID_LENGTH));
        }
        String trimmed = content == null ? "" : content.strip();
        if (trimmed.isEmpty()) {
            throw new BusinessException(CommonErrorCode.INVALID_INPUT, "메시지 내용은 비어 있을 수 없습니다.");
        }
        if (trimmed.length() > MAX_CONTENT_LENGTH) {
            throw new BusinessException(CommonErrorCode.INVALID_INPUT,
                    "메시지는 %,d자 이하여야 합니다.".formatted(MAX_CONTENT_LENGTH));
        }
        return new ChatMessage(roomId, senderId, trimmed, clientMessageId);
    }
}
