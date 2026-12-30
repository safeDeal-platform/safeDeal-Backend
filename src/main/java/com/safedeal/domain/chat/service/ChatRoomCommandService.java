package com.safedeal.domain.chat.service;

import com.safedeal.domain.chat.dto.ChatRoomCreateRequest;
import com.safedeal.domain.chat.dto.ChatRoomCreateResponse;
import com.safedeal.domain.chat.entity.ChatRoom;
import com.safedeal.global.util.UniqueViolations;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class ChatRoomCommandService {

    private final ChatRoomCreator chatRoomCreator;

    public ChatRoomCreateResponse open(Long buyerId, ChatRoomCreateRequest request) {
        try {
            return chatRoomCreator.open(buyerId, request);
        } catch (DataIntegrityViolationException e) {
            if (!UniqueViolations.causedBy(e, ChatRoom.UK_BUYER_LISTING)) {
                throw e;
            }
            return chatRoomCreator.open(buyerId, request);
        }
    }
}
