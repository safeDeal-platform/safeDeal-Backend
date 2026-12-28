package com.safedeal.domain.chat.repository;

import com.safedeal.domain.chat.entity.ChatMessage;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface ChatMessageRepository extends JpaRepository<ChatMessage, Long> {

    Optional<ChatMessage> findByRoomIdAndClientMessageId(Long roomId, String clientMessageId);

    boolean existsByIdAndRoomId(Long id, Long roomId);

    boolean existsByIdAndRoomIdAndSenderId(Long id, Long roomId, Long senderId);
}
