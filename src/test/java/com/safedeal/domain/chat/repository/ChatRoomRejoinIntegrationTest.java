package com.safedeal.domain.chat.repository;

import com.safedeal.domain.chat.entity.ChatRoom;
import com.safedeal.testsupport.IntegrationTestSupport;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

class ChatRoomRejoinIntegrationTest extends IntegrationTestSupport {

    @Autowired
    ChatRoomRepository chatRoomRepository;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Autowired
    EntityManager entityManager;

    private Long roomId;
    private TransactionTemplate outer;
    private TransactionTemplate inner;

    @BeforeEach
    void setUp() {
        roomId = chatRoomRepository.saveAndFlush(
                ChatRoom.open("01J3ARSNIPREJOIN0000000001", 10L, 20L, 30L)).getId();
        outer = new TransactionTemplate(transactionManager);
        inner = new TransactionTemplate(transactionManager);
        inner.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @AfterEach
    void cleanUp() {
        chatRoomRepository.deleteAllInBatch();
    }

    private void hideForBuyer() {
        outer.executeWithoutResult(status -> entityManager
                .createNativeQuery("UPDATE chat_rooms SET buyer_hidden_at = NOW(6) WHERE id = :id")
                .setParameter("id", roomId)
                .executeUpdate());
    }

    @Test
    @DisplayName("재진입 복구는 그 사이 다른 트랜잭션이 올린 판매자 읽음 커서를 옛 값으로 되돌리지 않는다")
    void rejoin_doesNotClobberCursorRaisedByAnotherTransaction() {
        hideForBuyer();

        outer.executeWithoutResult(status -> {
            ChatRoom loaded = chatRoomRepository.findById(roomId).orElseThrow();
            assertThat(loaded.getBuyerHiddenAt()).isNotNull();
            assertThat(loaded.getSellerLastReadMessageId()).isZero();

            inner.executeWithoutResult(s ->
                    chatRoomRepository.markSellerRead(roomId, 9L, Instant.now()));

            int updated = chatRoomRepository.rejoinAsBuyer(roomId, Instant.now());
            assertThat(updated).isEqualTo(1);
        });

        ChatRoom after = chatRoomRepository.findById(roomId).orElseThrow();
        assertThat(after.getBuyerHiddenAt()).isNull();
        assertThat(after.getSellerLastReadMessageId())
                .as("다른 트랜잭션이 올린 판매자 커서가 유지돼야 한다")
                .isEqualTo(9L);
    }

    @Test
    @DisplayName("이미 보이는 방에 복구를 걸면 0행이고, 몇 번을 걸어도 결과가 같다 (멱등)")
    void rejoin_onVisibleRoom_isNoop() {
        int first = outer.execute(status -> chatRoomRepository.rejoinAsBuyer(roomId, Instant.now()));
        int second = outer.execute(status -> chatRoomRepository.rejoinAsBuyer(roomId, Instant.now()));

        assertThat(first).isZero();
        assertThat(second).isZero();
        assertThat(chatRoomRepository.findById(roomId).orElseThrow().getBuyerHiddenAt()).isNull();
    }

    @Test
    @DisplayName("복구는 구매자 숨김만 건드리고 판매자 숨김은 그대로 둔다")
    void rejoin_leavesSellerHiddenUntouched() {
        outer.executeWithoutResult(status -> entityManager
                .createNativeQuery("UPDATE chat_rooms SET buyer_hidden_at = NOW(6), "
                        + "seller_hidden_at = '2026-09-01 00:00:00.000000' WHERE id = :id")
                .setParameter("id", roomId)
                .executeUpdate());
        Instant sellerHiddenBefore = chatRoomRepository.findById(roomId).orElseThrow().getSellerHiddenAt();
        assertThat(sellerHiddenBefore).isNotNull();

        outer.executeWithoutResult(status ->
                chatRoomRepository.rejoinAsBuyer(roomId, Instant.now()));

        ChatRoom after = chatRoomRepository.findById(roomId).orElseThrow();
        assertThat(after.getBuyerHiddenAt()).isNull();
        assertThat(after.getSellerHiddenAt())
                .as("복구가 판매자 숨김 시각을 바꾸면 안 된다")
                .isEqualTo(sellerHiddenBefore);
    }
}
