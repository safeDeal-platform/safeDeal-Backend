package com.safedeal.domain.notification.dto;

import com.safedeal.domain.notification.entity.Notification;

import java.util.List;

public record NotificationListResponse(
        List<NotificationItemResponse> items,
        Long latestId
) {

    public static NotificationListResponse of(List<Notification> notifications) {
        List<NotificationItemResponse> items = notifications.stream()
                .map(NotificationItemResponse::from)
                .toList();
        Long latestId = notifications.stream()
                .map(Notification::getId)
                .max(Long::compareTo)
                .orElse(null);
        return new NotificationListResponse(items, latestId);
    }
}
