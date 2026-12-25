package com.safedeal.domain.notification.controller;

import com.safedeal.domain.notification.dto.NotificationListResponse;
import com.safedeal.domain.notification.dto.UnreadCountResponse;
import com.safedeal.domain.notification.service.NotificationCommandService;
import com.safedeal.domain.notification.service.NotificationQueryService;
import com.safedeal.global.response.ApiResponse;
import com.safedeal.global.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/notifications")
@RequiredArgsConstructor
public class NotificationController {

    private final NotificationQueryService notificationQueryService;
    private final NotificationCommandService notificationCommandService;

    @GetMapping
    public ApiResponse<NotificationListResponse> getNotifications(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(required = false) Long sinceId) {
        return ApiResponse.success(
                notificationQueryService.getNotifications(user.userId(), sinceId));
    }

    @GetMapping("/unread-count")
    public ApiResponse<UnreadCountResponse> getUnreadCount(
            @AuthenticationPrincipal AuthenticatedUser user) {
        return ApiResponse.success(notificationQueryService.getUnreadCount(user.userId()));
    }

    @PatchMapping("/{notificationId}/read")
    public ApiResponse<Void> markAsRead(
            @AuthenticationPrincipal AuthenticatedUser user,
            @PathVariable Long notificationId) {
        notificationCommandService.markAsRead(user.userId(), notificationId);
        return ApiResponse.success();
    }
}
