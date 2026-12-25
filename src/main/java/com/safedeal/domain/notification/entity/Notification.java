package com.safedeal.domain.notification.entity;

import com.safedeal.global.entity.MutableEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;

@Entity
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Table(
        name = "notifications",
        indexes = {
                @Index(name = "idx_notifications_user_id", columnList = "user_id, id"),
                @Index(name = "idx_notifications_target", columnList = "target_type, target_id"),
                @Index(name = "idx_notifications_unread", columnList = "user_id, channel, read_at")
        }
)
public class Notification extends MutableEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40, updatable = false)
    private NotificationType type;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20, updatable = false)
    private NotificationChannel channel;

    @Column(nullable = false, length = 200, updatable = false)
    private String title;

    @Column(nullable = false, columnDefinition = "TEXT", updatable = false)
    private String body;

    @Enumerated(EnumType.STRING)
    @Column(name = "target_type", length = 30, updatable = false)
    private NotificationTargetType targetType;

    @Column(name = "target_id", length = 40, updatable = false)
    private String targetId;

    @Column(columnDefinition = "json")
    private String metadata;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private NotificationStatus status;

    @Column(name = "retry_count", nullable = false)
    private int retryCount;

    @Column(name = "read_at")
    private Instant readAt;

    private Notification(Long userId, NotificationType type, NotificationChannel channel,
                         String title, String body,
                         NotificationTargetType targetType, String targetId,
                         String metadata, NotificationStatus status) {
        this.userId = userId;
        this.type = type;
        this.channel = channel;
        this.title = title;
        this.body = body;
        this.targetType = targetType;
        this.targetId = targetId;
        this.metadata = metadata;
        this.status = status;
        this.retryCount = 0;
    }

    public static Notification inApp(Long userId, NotificationType type,
                                     String title, String body,
                                     NotificationTargetType targetType, String targetId,
                                     String metadata) {
        return new Notification(userId, type, NotificationChannel.IN_APP,
                title, body, targetType, targetId, metadata, NotificationStatus.SENT);
    }

    public void markAsRead(Instant readAt) {
        if (this.readAt == null) {
            this.readAt = readAt;
        }
    }

    public boolean isRead() {
        return readAt != null;
    }
}
