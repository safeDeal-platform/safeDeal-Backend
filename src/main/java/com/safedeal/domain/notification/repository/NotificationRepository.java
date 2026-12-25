package com.safedeal.domain.notification.repository;

import com.safedeal.domain.notification.entity.Notification;
import com.safedeal.domain.notification.entity.NotificationChannel;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface NotificationRepository extends JpaRepository<Notification, Long> {

    List<Notification> findTop10ByUserIdAndChannelOrderByIdDesc(Long userId, NotificationChannel channel);

    List<Notification> findTop10ByUserIdAndChannelAndIdGreaterThanOrderByIdAsc(
            Long userId, NotificationChannel channel, Long sinceId);

    Optional<Notification> findByIdAndUserId(Long id, Long userId);

    long countByUserIdAndChannelAndReadAtIsNull(Long userId, NotificationChannel channel);
}
