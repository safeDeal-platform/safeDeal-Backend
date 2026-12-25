package com.safedeal.domain.notification.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.safedeal.domain.notification.entity.Notification;
import com.safedeal.domain.notification.entity.NotificationTargetType;
import com.safedeal.domain.notification.entity.NotificationType;

import java.time.Instant;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record NotificationItemResponse(
        Long notificationId,
        NotificationType type,
        String title,
        String body,
        NotificationTargetType targetType,
        String targetId,
        boolean isRead,
        Instant createdAt
) {

    public static NotificationItemResponse from(Notification n) {
        return new NotificationItemResponse(
                n.getId(),
                n.getType(),
                n.getTitle(),
                n.getBody(),
                n.getTargetType(),
                n.getTargetId(),
                n.isRead(),
                n.getCreatedAt()
        );
    }
}
