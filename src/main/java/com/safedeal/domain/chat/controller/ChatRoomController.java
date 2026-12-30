package com.safedeal.domain.chat.controller;

import com.safedeal.domain.chat.dto.ChatReadRequest;
import com.safedeal.domain.chat.dto.ChatReadResponse;
import com.safedeal.domain.chat.dto.ChatRoomCreateRequest;
import com.safedeal.domain.chat.dto.ChatRoomCreateResponse;
import com.safedeal.domain.chat.service.ChatReadCommandService;
import com.safedeal.domain.chat.service.ChatRoomCommandService;
import com.safedeal.global.response.ApiResponse;
import com.safedeal.global.security.AuthenticatedUser;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/chat/rooms")
@RequiredArgsConstructor
public class ChatRoomController {

    private final ChatRoomCommandService chatRoomCommandService;
    private final ChatReadCommandService chatReadCommandService;

    @PostMapping
    public ApiResponse<ChatRoomCreateResponse> open(
            @AuthenticationPrincipal AuthenticatedUser user,
            @Valid @RequestBody ChatRoomCreateRequest request) {
        return ApiResponse.success(chatRoomCommandService.open(user.userId(), request));
    }

    @PatchMapping("/{roomId}/read")
    public ApiResponse<ChatReadResponse> markAsRead(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable String roomId,
            @Valid @RequestBody ChatReadRequest request) {
        return ApiResponse.success(
                chatReadCommandService.markAsRead(user.userId(), roomId, request.lastReadMessageId()));
    }
}
