package com.safedeal.domain.notification.service;

import com.safedeal.domain.notification.dto.NotificationListResponse;
import com.safedeal.domain.notification.dto.UnreadCountResponse;
import com.safedeal.domain.notification.entity.Notification;
import com.safedeal.domain.notification.entity.NotificationChannel;
import com.safedeal.domain.notification.repository.NotificationRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class NotificationQueryService {

    private final NotificationRepository notificationRepository;

    public NotificationListResponse getNotifications(Long userId, Long sinceId) {
        if (sinceId == null) {
            List<Notification> notifications = notificationRepository
                    .findTop10ByUserIdAndChannelOrderByIdDesc(userId, NotificationChannel.IN_APP);
            return NotificationListResponse.of(notifications);
        }

        List<Notification> oldestUnseenFirst = notificationRepository
                .findTop10ByUserIdAndChannelAndIdGreaterThanOrderByIdAsc(
                        userId, NotificationChannel.IN_APP, sinceId);
        List<Notification> newestFirst = new ArrayList<>(oldestUnseenFirst);
        Collections.reverse(newestFirst);
        return NotificationListResponse.of(newestFirst);
    }

    public UnreadCountResponse getUnreadCount(Long userId) {
        long unreadCount = notificationRepository
                .countByUserIdAndChannelAndReadAtIsNull(userId, NotificationChannel.IN_APP);
        return new UnreadCountResponse(unreadCount);
    }
}
