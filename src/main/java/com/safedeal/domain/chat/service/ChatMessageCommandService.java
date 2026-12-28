package com.safedeal.domain.chat.service;

import com.safedeal.domain.chat.dto.ChatMessageAppendCommand;
import com.safedeal.domain.chat.dto.ChatMessageAppendResult;
import com.safedeal.domain.chat.entity.ChatMessage;
import com.safedeal.global.util.UniqueViolations;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class ChatMessageCommandService {

    private final ChatMessageAppender chatMessageAppender;

    public ChatMessageAppendResult append(Long senderId, ChatMessageAppendCommand command) {
        try {
            return chatMessageAppender.append(senderId, command);
        } catch (DataIntegrityViolationException e) {
            if (!UniqueViolations.causedBy(e, ChatMessage.UK_ROOM_CLIENT_MSG)) {
                throw e;
            }
            return chatMessageAppender.append(senderId, command);
        }
    }
}
