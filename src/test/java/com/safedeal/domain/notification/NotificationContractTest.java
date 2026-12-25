package com.safedeal.domain.notification;

import com.safedeal.domain.notification.dto.NotificationListResponse;
import com.safedeal.domain.notification.entity.Notification;
import com.safedeal.domain.notification.entity.NotificationTargetType;
import com.safedeal.domain.notification.entity.NotificationType;
import com.safedeal.domain.notification.repository.NotificationRepository;
import com.safedeal.global.security.AuthenticatedUser;
import com.safedeal.testsupport.IntegrationTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Transactional
@AutoConfigureMockMvc
class NotificationContractTest extends IntegrationTestSupport {

    private static final Long USER_ID = 42L;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @Autowired
    NotificationRepository notificationRepository;

    @ParameterizedTest
    @CsvSource({
            "GET, /api/notifications",
            "GET, /api/notifications/unread-count",
            "PATCH, /api/notifications/1/read"})
    @DisplayName("로그인하지 않으면 알림 API는 모두 401(C005)이다")
    void anonymousIsUnauthorized(String method, String path) throws Exception {
        mockMvc.perform(request(HttpMethod.valueOf(method), path))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("C005"));
    }

    @Test
    @DisplayName("목록 항목은 정해진 8개 필드만 내려주고 metadata·channel·status는 숨긴다")
    void itemExposesOnlyContractFields() throws Exception {
        notificationRepository.saveAndFlush(priceDrop());

        mockMvc.perform(get("/api/notifications").with(loginUser()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].keys()").value(containsInAnyOrder(
                        "notificationId", "type", "title", "body",
                        "targetType", "targetId", "isRead", "createdAt")));
    }

    @Test
    @DisplayName("앱 알림은 전송 완료(SENT) 상태로 만들고 종류·채널·상태·대상을 이름으로 저장한다")
    void inAppNotificationIsStoredAsSentByName() {
        Long id = notificationRepository.saveAndFlush(priceDrop()).getId();

        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT type, channel, status, target_type FROM notifications WHERE id = ?", id);

        assertThat(row).containsOnly(
                Map.entry("type", "PRICE_DROP"),
                Map.entry("channel", "IN_APP"),
                Map.entry("status", "SENT"),
                Map.entry("target_type", "LISTING"));
    }

    @Test
    @DisplayName("이미 공개한 알림 종류 이름은 바꾸거나 없애지 않는다")
    void publishedTypeNamesAreKept() {
        assertThat(NotificationType.values()).extracting(Enum::name).contains(
                "PRICE_DROP", "CHAT", "CHATBOT_REPLY",
                "TRADE_PROCESS", "VERIFICATION_COMPLETE", "REPORT");
    }

    @Test
    @DisplayName("latestId는 목록 순서와 상관없이 가장 큰 id다")
    void latestIdIsMaxRegardlessOfOrder() {
        NotificationListResponse response = NotificationListResponse.of(
                List.of(withId(5L), withId(9L), withId(7L)));

        assertThat(response.latestId()).isEqualTo(9L);
    }

    @Test
    @DisplayName("안 읽은 개수는 99를 넘어도 실제 값을 내려준다")
    void unreadCountIsNotCapped() throws Exception {
        notificationRepository.saveAllAndFlush(
                IntStream.range(0, 101).mapToObj(i -> priceDrop()).toList());

        mockMvc.perform(get("/api/notifications/unread-count").with(loginUser()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.unreadCount").value(101));
    }

    private static Notification priceDrop() {
        return Notification.inApp(USER_ID, NotificationType.PRICE_DROP, "찜한 매물 가격 인하", "본문",
                NotificationTargetType.LISTING, "01J3ARSNIP", "{\"previousPrice\": 1000000}");
    }

    private static Notification withId(Long id) {
        Notification notification = priceDrop();
        ReflectionTestUtils.setField(notification, "id", id);
        return notification;
    }

    private static RequestPostProcessor loginUser() {
        return authentication(new UsernamePasswordAuthenticationToken(
                new AuthenticatedUser(USER_ID, "USER"), null,
                List.of(new SimpleGrantedAuthority("ROLE_USER"))));
    }
}
