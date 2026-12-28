package com.safedeal.domain.chat.service;

import com.safedeal.domain.chat.dto.ChatMessageAppendCommand;
import com.safedeal.domain.chat.dto.ChatMessageAppendResult;
import com.safedeal.domain.chat.dto.ChatRoomCreateRequest;
import com.safedeal.domain.chat.dto.ChatRoomCreateResponse;
import com.safedeal.domain.chat.entity.ChatMessage;
import com.safedeal.domain.chat.entity.ChatRoom;
import com.safedeal.domain.chat.repository.ChatMessageRepository;
import com.safedeal.domain.chat.repository.ChatRoomRepository;
import com.safedeal.domain.listing.entity.ItemCondition;
import com.safedeal.domain.listing.entity.Listing;
import com.safedeal.domain.listing.repository.CategoryRepository;
import com.safedeal.domain.listing.repository.ListingRepository;
import com.safedeal.testsupport.IntegrationTestSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.invocation.InvocationOnMock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mockingDetails;

class ChatTransactionContractTest extends IntegrationTestSupport {

    private static final Long BUYER = 20L;
    private static final Long SELLER = 30L;
    private static final String ROOM_PUBLIC_ID = "01J3ARSNIPCHATCONTRACT0001";
    private static final String LISTING_PUBLIC_ID = "01J3ARSNIPCHATCONTRACT0002";

    @MockitoSpyBean
    ChatRoomRepository chatRoomRepository;

    @Autowired
    ChatMessageRepository chatMessageRepository;

    @Autowired
    ChatRoomCommandService chatRoomCommandService;

    @Autowired
    ChatMessageCommandService chatMessageCommandService;

    @Autowired
    ListingRepository listingRepository;

    @Autowired
    CategoryRepository categoryRepository;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Autowired
    JdbcTemplate jdbcTemplate;

    @AfterEach
    void removeCreatedRows() {
        chatMessageRepository.deleteAllInBatch();
        chatRoomRepository.deleteAllInBatch();
        listingRepository.deleteAllInBatch();
    }

    @Test
    @DisplayName("방 생성이 동시 클릭에 져서 실패해도, 새 트랜잭션으로 다시 시도해 성공한다")
    void roomRetryStartsInNewTransaction() {
        saveListing();
        doThrow(UniqueViolationFixtures.violationOf("chat_rooms", ChatRoom.UK_BUYER_LISTING))
                .doAnswer(ChatTransactionContractTest::callThrough)
                .when(chatRoomRepository).findByBuyerIdAndListingId(anyLong(), anyLong());

        ChatRoomCreateResponse response =
                chatRoomCommandService.open(BUYER, new ChatRoomCreateRequest(LISTING_PUBLIC_ID));

        assertThat(response.created()).isTrue();
        assertThat(chatRoomRepository.findAll()).extracting(ChatRoom::getPublicId)
                .containsExactly(response.roomId());
    }

    @Test
    @DisplayName("메시지 저장이 재전송 충돌로 실패하면, 첫 시도는 되돌리고 새 트랜잭션으로 한 건만 저장한다")
    void messageRetryStartsInNewTransaction() {
        saveRoom();
        doThrow(UniqueViolationFixtures.violationOf("chat_messages", ChatMessage.UK_ROOM_CLIENT_MSG))
                .doAnswer(ChatTransactionContractTest::callThrough)
                .when(chatRoomRepository).markBuyerRead(anyLong(), anyLong(), any());

        ChatMessageAppendResult result = append();

        assertThat(chatMessageRepository.findAll()).extracting(ChatMessage::getId)
                .containsExactly(result.messageId());
        assertThat(room().getBuyerLastReadMessageId()).isEqualTo(result.messageId());
    }

    @Test
    @DisplayName("보낸 사람의 읽음 커서를 올리지 못하면 메시지도 저장되지 않는다")
    void messageAndSenderCursorAreSavedTogether() {
        saveRoom();
        doThrow(new DataAccessResourceFailureException("연결 끊김"))
                .when(chatRoomRepository).markBuyerRead(anyLong(), anyLong(), any());

        assertThatThrownBy(this::append).isInstanceOf(DataAccessResourceFailureException.class);

        assertThat(chatMessageRepository.count()).isZero();
        assertThat(room().getBuyerLastReadMessageId()).isZero();
    }

    @Test
    @DisplayName("판매자 읽음 커서도 뒤로 가지 않는다")
    void sellerCursorNeverGoesBack() {
        Long roomId = saveRoom();

        assertThat(markSellerRead(roomId, 7L)).isEqualTo(1);
        assertThat(markSellerRead(roomId, 7L)).isZero();
        assertThat(markSellerRead(roomId, 3L)).isZero();

        assertThat(room().getSellerLastReadMessageId()).isEqualTo(7L);
    }

    @Test
    @DisplayName("재전송 키와 읽음 커서는 DB에서도 비워 둘 수 없다")
    void resendKeyAndCursorsAreNotNullInDatabase() {
        assertThat(jdbcTemplate.queryForList("""
                SELECT column_name FROM information_schema.columns
                WHERE table_schema = DATABASE() AND is_nullable = 'NO'
                  AND ((table_name = 'chat_messages' AND column_name = 'client_message_id')
                    OR (table_name = 'chat_rooms' AND column_name LIKE '%last_read_message_id'))
                """, String.class))
                .containsExactlyInAnyOrder(
                        "client_message_id", "buyer_last_read_message_id", "seller_last_read_message_id");
    }

    @Test
    @DisplayName("메시지 목록 조회용 인덱스는 방 번호, 메시지 번호 순서다")
    void messageListIndexIsRoomThenId() {
        assertThat(jdbcTemplate.queryForList("""
                SELECT column_name FROM information_schema.statistics
                WHERE table_schema = DATABASE() AND table_name = 'chat_messages'
                  AND index_name = 'idx_chat_messages_room_id'
                ORDER BY seq_in_index
                """, String.class))
                .containsExactly("room_id", "id");
    }

    private static Object callThrough(InvocationOnMock invocation) throws Throwable {
        return mockingDetails(invocation.getMock()).getMockCreationSettings().getDefaultAnswer().answer(invocation);
    }

    private void saveListing() {
        listingRepository.saveAndFlush(Listing.register(
                LISTING_PUBLIC_ID, SELLER, "채팅 규칙 테스트용 매물", "설명", 500_000,
                categoryRepository.findByCode("DIGITAL_PHONE").orElseThrow(),
                ItemCondition.USED, "서울특별시", "강남구", false));
    }

    private Long saveRoom() {
        return chatRoomRepository.saveAndFlush(ChatRoom.open(ROOM_PUBLIC_ID, 99L, BUYER, SELLER)).getId();
    }

    private ChatRoom room() {
        return chatRoomRepository.findByPublicIdAndParticipant(ROOM_PUBLIC_ID, BUYER).orElseThrow();
    }

    private ChatMessageAppendResult append() {
        return chatMessageCommandService.append(BUYER,
                new ChatMessageAppendCommand(ROOM_PUBLIC_ID, "안녕하세요", "c-contract-1"));
    }

    private int markSellerRead(Long roomId, Long messageId) {
        return new TransactionTemplate(transactionManager).execute(
                status -> chatRoomRepository.markSellerRead(roomId, messageId, Instant.now()));
    }
}
