package com.safedeal.domain.chat;

import com.safedeal.domain.chat.controller.ChatRoomController;
import com.safedeal.domain.chat.dto.ChatMessageAppendResult;
import com.safedeal.domain.chat.dto.ChatRoomCreateRequest;
import com.safedeal.domain.chat.dto.ChatRoomCreateResponse;
import com.safedeal.domain.chat.entity.ChatMessage;
import com.safedeal.domain.chat.entity.ChatRoom;
import com.safedeal.domain.chat.service.ChatReadCommandService;
import com.safedeal.domain.chat.service.ChatRoomCommandService;
import com.safedeal.domain.listing.entity.ListingStatus;
import com.safedeal.global.exception.BusinessException;
import com.safedeal.global.exception.CommonErrorCode;
import com.safedeal.global.exception.GlobalExceptionHandler;
import com.safedeal.global.security.AuthenticatedUser;
import jakarta.persistence.Column;
import jakarta.persistence.Id;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ChatContractTest {

    private static final Long LOGGED_IN_USER = 42L;
    private static final String LISTING_ID = "01J3ARSNIPLISTING000000000";

    private final ChatRoomCommandService chatRoomCommandService = mock(ChatRoomCommandService.class);

    private final MockMvc mockMvc = MockMvcBuilders
            .standaloneSetup(new ChatRoomController(chatRoomCommandService, mock(ChatReadCommandService.class)))
            .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();

    @BeforeEach
    void login() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                new AuthenticatedUser(LOGGED_IN_USER, "USER"), null, List.of()));
    }

    @AfterEach
    void logout() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("본문에 다른 구매자 번호를 넣어도 구매자는 로그인한 사람이다")
    void buyerInBodyIsIgnored() throws Exception {
        ChatRoomCreateRequest request = new ChatRoomCreateRequest(LISTING_ID);
        when(chatRoomCommandService.open(LOGGED_IN_USER, request))
                .thenReturn(new ChatRoomCreateResponse("room", true, ListingStatus.ACTIVE));

        mockMvc.perform(post("/api/chat/rooms").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"listingId\":\"%s\",\"buyerId\":999,\"userId\":999}".formatted(LISTING_ID)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.roomId").value("room"));

        verify(chatRoomCommandService).open(LOGGED_IN_USER, request);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 25, 27})
    @DisplayName("매물 식별자가 26자가 아니면 서비스까지 가지 않고 400 C001이다")
    void listingIdMustBeUlidLength(int length) throws Exception {
        mockMvc.perform(post("/api/chat/rooms").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"listingId\":\"%s\"}".formatted("1".repeat(length))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("C001"));

        verifyNoInteractions(chatRoomCommandService);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = "   ")
    @DisplayName("요청 검증을 거치지 않아도 clientMessageId가 비면 메시지를 만들 수 없다")
    void messageRequiresClientMessageId(String clientMessageId) {
        assertInvalidInput(() -> ChatMessage.write(10L, 20L, "안녕", clientMessageId));
    }

    @Test
    @DisplayName("clientMessageId는 64자까지 받는다")
    void clientMessageIdAllowsUpTo64() {
        assertThat(ChatMessage.write(10L, 20L, "안녕", "c".repeat(64)).getClientMessageId()).hasSize(64);
        assertInvalidInput(() -> ChatMessage.write(10L, 20L, "안녕", "c".repeat(65)));
    }

    @Test
    @DisplayName("메시지 내용은 1,000자까지 받고, 내용이 없으면 거절한다")
    void contentAllowsUpTo1000() {
        assertThat(ChatMessage.write(10L, 20L, "가".repeat(1_000), "c-1").getContent()).hasSize(1_000);
        assertInvalidInput(() -> ChatMessage.write(10L, 20L, "가".repeat(1_001), "c-1"));
        assertInvalidInput(() -> ChatMessage.write(10L, 20L, null, "c-1"));
    }

    @Test
    @DisplayName("방 번호나 보낸 사람이 없는 메시지는 만들 수 없다")
    void messageRequiresRoomAndSender() {
        assertThatThrownBy(() -> ChatMessage.write(null, 20L, "안녕", "c-1"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ChatMessage.write(10L, null, "안녕", "c-1"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    @DisplayName("메시지는 분쟁 증거라 저장한 뒤 어떤 컬럼도 고칠 수 없다")
    void messageColumnsAreNotUpdatable() {
        assertThat(updatableColumns(ChatMessage.class)).isEmpty();
    }

    @Test
    @DisplayName("방의 식별자, 매물, 구매자, 판매자는 만든 뒤 고칠 수 없다")
    void roomIdentityIsNotUpdatable() {
        assertThat(updatableColumns(ChatRoom.class))
                .doesNotContain("publicId", "listingId", "buyerId", "sellerId");
    }

    @Test
    @DisplayName("방 엔티티에는 값을 바꾸는 메서드가 없다. 변경은 저장소의 조건부 UPDATE로만 한다")
    void roomHasNoMutator() {
        assertThat(Arrays.stream(ChatRoom.class.getDeclaredMethods())
                .filter(method -> !Modifier.isStatic(method.getModifiers()) && !method.isSynthetic())
                .filter(method -> method.getReturnType() == void.class)
                .map(Method::getName))
                .isEmpty();
    }

    @Test
    @DisplayName("메시지 저장 결과의 항목은 실시간 전송 명세(CHT-2)의 payload와 같다")
    void appendResultMatchesBroadcastPayload() {
        assertThat(Arrays.stream(ChatMessageAppendResult.class.getRecordComponents()).map(RecordComponent::getName))
                .containsExactly("messageId", "roomId", "senderId", "content", "clientMessageId", "createdAt");
    }

    private static List<String> updatableColumns(Class<?> entity) {
        List<Field> columns = Arrays.stream(entity.getDeclaredFields())
                .filter(field -> !Modifier.isStatic(field.getModifiers()) && !field.isAnnotationPresent(Id.class))
                .toList();
        assertThat(columns).isNotEmpty();
        return columns.stream()
                .filter(ChatContractTest::isUpdatable)
                .map(Field::getName)
                .toList();
    }

    private static boolean isUpdatable(Field field) {
        Column column = field.getAnnotation(Column.class);
        return column == null || column.updatable();
    }

    private static void assertInvalidInput(ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.getErrorCode()).isEqualTo(CommonErrorCode.INVALID_INPUT));
    }
}
