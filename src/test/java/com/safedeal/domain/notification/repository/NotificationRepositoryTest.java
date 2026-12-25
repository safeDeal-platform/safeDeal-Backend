package com.safedeal.domain.notification.repository;

import com.safedeal.domain.notification.entity.Notification;
import com.safedeal.domain.notification.entity.NotificationChannel;
import com.safedeal.domain.notification.entity.NotificationTargetType;
import com.safedeal.domain.notification.entity.NotificationType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles({"local", "test"})
@Transactional
@Testcontainers
class NotificationRepositoryTest {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.0.36");

    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7.2-alpine")
            .withExposedPorts(6379);

    @DynamicPropertySource
    static void infra(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", MYSQL::getJdbcUrl);
        registry.add("spring.datasource.username", MYSQL::getUsername);
        registry.add("spring.datasource.password", MYSQL::getPassword);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @Autowired
    NotificationRepository notificationRepository;

    private static final Long USER = 42L;
    private static final Long OTHER_USER = 99L;

    private Notification inApp() {
        return Notification.inApp(USER, NotificationType.PRICE_DROP, "제목", "본문",
                NotificationTargetType.LISTING, "01J3ARSNIP", null);
    }

    @Test
    @DisplayName("사용자·IN_APP 채널만, id 내림차순으로 조회한다 (다른 사용자·EMAIL 제외)")
    void findsOnlyOwnInAppOrderedDesc() {
        Notification first = notificationRepository.save(inApp());
        Notification second = notificationRepository.save(inApp());
        notificationRepository.save(Notification.inApp(OTHER_USER, NotificationType.CHAT, "t", "b", null, null, null));
        Notification email = inApp();
        ReflectionTestUtils.setField(email, "channel", NotificationChannel.EMAIL);
        notificationRepository.save(email);

        List<Notification> result =
                notificationRepository.findTop10ByUserIdAndChannelOrderByIdDesc(USER, NotificationChannel.IN_APP);

        assertThat(result).extracting(Notification::getId)
                .containsExactly(second.getId(), first.getId());
    }

    @Test
    @DisplayName("sinceId 초과분만, id 오름차순(오래된 것부터)으로 조회한다 (증분 폴링)")
    void findsOnlyAfterSinceId() {
        Notification first = notificationRepository.save(inApp());
        Notification second = notificationRepository.save(inApp());

        List<Notification> result = notificationRepository
                .findTop10ByUserIdAndChannelAndIdGreaterThanOrderByIdAsc(
                        USER, NotificationChannel.IN_APP, first.getId());

        assertThat(result).extracting(Notification::getId).containsExactly(second.getId());
    }

    @Test
    @DisplayName("표시 상한 10개를 넘겨 저장해도 최신 10개만 조회된다")
    void capsAtTen() {
        for (int i = 0; i < 12; i++) {
            notificationRepository.save(inApp());
        }

        List<Notification> result =
                notificationRepository.findTop10ByUserIdAndChannelOrderByIdDesc(USER, NotificationChannel.IN_APP);

        assertThat(result).hasSize(10);
    }

    @Test
    @DisplayName("증분분이 10개를 넘으면 최신이 아니라 가장 오래된 미수신 10개부터 반환한다 (gap 방지)")
    void findsOldestUnseenFirst_whenBacklogExceedsTen() {
        List<Notification> saved = new ArrayList<>();
        for (int i = 0; i < 25; i++) {
            saved.add(notificationRepository.save(inApp()));
        }
        Long sinceId = saved.get(9).getId();

        List<Notification> result = notificationRepository
                .findTop10ByUserIdAndChannelAndIdGreaterThanOrderByIdAsc(
                        USER, NotificationChannel.IN_APP, sinceId);

        assertThat(result).extracting(Notification::getId)
                .containsExactly(
                        saved.get(10).getId(), saved.get(11).getId(), saved.get(12).getId(),
                        saved.get(13).getId(), saved.get(14).getId(), saved.get(15).getId(),
                        saved.get(16).getId(), saved.get(17).getId(), saved.get(18).getId(),
                        saved.get(19).getId());
    }

    @Test
    @DisplayName("읽음 처리 대상은 본인 알림만 조회된다")
    void findsOwnNotificationById() {
        Notification saved = notificationRepository.save(inApp());

        assertThat(notificationRepository.findByIdAndUserId(saved.getId(), USER))
                .isPresent();
    }

    @Test
    @DisplayName("남의 알림은 id가 맞아도 조회되지 않는다 (IDOR 방지)")
    void doesNotFindOthersNotification() {
        Notification saved = notificationRepository.save(inApp());

        assertThat(notificationRepository.findByIdAndUserId(saved.getId(), OTHER_USER))
                .isEmpty();
    }

    @Test
    @DisplayName("안 읽은 IN_APP 알림 개수를 센다 (읽은 것·다른 사용자·EMAIL 채널 제외)")
    void countsUnreadInAppOnly() {
        notificationRepository.save(inApp());
        Notification read = notificationRepository.save(inApp());
        read.markAsRead(Instant.now());
        notificationRepository.save(Notification.inApp(OTHER_USER, NotificationType.CHAT, "t", "b", null, null, null));
        Notification email = inApp();
        ReflectionTestUtils.setField(email, "channel", NotificationChannel.EMAIL);
        notificationRepository.save(email);
        notificationRepository.flush();

        long unread = notificationRepository
                .countByUserIdAndChannelAndReadAtIsNull(USER, NotificationChannel.IN_APP);

        assertThat(unread).isEqualTo(1);
    }

    @Test
    @DisplayName("안읽은 알림이 없으면 0을 반환한다")
    void countsZeroWhenNoUnread() {
        long unread = notificationRepository
                .countByUserIdAndChannelAndReadAtIsNull(USER, NotificationChannel.IN_APP);

        assertThat(unread).isZero();
    }

    @Test
    @DisplayName("read_at은 저장 후에도 null이고, 읽음 처리하면 값이 남는다")
    void persistsReadAt() {
        Notification saved = notificationRepository.save(inApp());
        assertThat(saved.getReadAt()).isNull();

        saved.markAsRead(Instant.parse("2026-09-06T10:00:00Z"));
        notificationRepository.flush();

        assertThat(notificationRepository.findByIdAndUserId(saved.getId(), USER))
                .get()
                .extracting(Notification::getReadAt)
                .isEqualTo(Instant.parse("2026-09-06T10:00:00Z"));
    }
}
