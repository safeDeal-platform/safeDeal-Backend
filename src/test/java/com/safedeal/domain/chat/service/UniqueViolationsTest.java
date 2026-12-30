package com.safedeal.domain.chat.service;

import com.safedeal.domain.chat.entity.ChatMessage;
import com.safedeal.domain.chat.entity.ChatRoom;
import com.safedeal.domain.chat.repository.ChatMessageRepository;
import com.safedeal.domain.chat.repository.ChatRoomRepository;
import com.safedeal.global.util.UniqueViolations;
import com.safedeal.testsupport.IntegrationTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

@Transactional
class UniqueViolationsTest extends IntegrationTestSupport {

    @Autowired
    ChatRoomRepository chatRoomRepository;

    @Autowired
    ChatMessageRepository chatMessageRepository;

    @Test
    @DisplayName("(buyer_id, listing_id) 중복 — 위반 제약 이름이 정확히 chat_rooms.uk_chat_rooms_buyer_listing이다")
    void buyerListingDuplicate_reportsExactConstraintName() {
        chatRoomRepository.saveAndFlush(ChatRoom.open("01J3ARSNIPROOM0000000001", 10L, 20L, 30L));

        Throwable error = catchThrowable(() -> chatRoomRepository.saveAndFlush(
                ChatRoom.open("01J3ARSNIPROOM0000000002", 10L, 20L, 30L)));

        assertThat(error).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(UniqueViolations.violatedConstraint(error))
                .isEqualTo("chat_rooms.uk_chat_rooms_buyer_listing");
        assertThat(UniqueViolations.causedBy(error, ChatRoom.UK_BUYER_LISTING)).isTrue();
        assertThat(UniqueViolations.causedBy(error, ChatRoom.UK_PUBLIC_ID)).isFalse();
    }

    @Test
    @DisplayName("public_id 중복 — 위반 제약 이름이 정확히 chat_rooms.uk_chat_rooms_public_id이고 buyer_listing으로 오인하지 않는다")
    void publicIdDuplicate_reportsExactConstraintName() {
        chatRoomRepository.saveAndFlush(ChatRoom.open("01J3ARSNIPROOM0000000001", 10L, 20L, 30L));

        Throwable error = catchThrowable(() -> chatRoomRepository.saveAndFlush(
                ChatRoom.open("01J3ARSNIPROOM0000000001", 11L, 21L, 30L)));

        assertThat(error).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(UniqueViolations.violatedConstraint(error))
                .isEqualTo("chat_rooms.uk_chat_rooms_public_id");
        assertThat(UniqueViolations.causedBy(error, ChatRoom.UK_PUBLIC_ID)).isTrue();
        assertThat(UniqueViolations.causedBy(error, ChatRoom.UK_BUYER_LISTING)).isFalse();
    }

    @Test
    @DisplayName("(room_id, client_message_id) 중복 — 위반 제약 이름이 정확히 chat_messages.uk_chat_messages_room_client_msg이다")
    void clientMessageDuplicate_reportsExactConstraintName() {
        chatMessageRepository.saveAndFlush(ChatMessage.write(10L, 20L, "안녕", "c-uuid-1"));

        Throwable error = catchThrowable(() -> chatMessageRepository.saveAndFlush(
                ChatMessage.write(10L, 20L, "또 안녕", "c-uuid-1")));

        assertThat(error).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(UniqueViolations.violatedConstraint(error))
                .isEqualTo("chat_messages.uk_chat_messages_room_client_msg");
        assertThat(UniqueViolations.causedBy(error, ChatMessage.UK_ROOM_CLIENT_MSG)).isTrue();
        assertThat(UniqueViolations.causedBy(error, ChatRoom.UK_BUYER_LISTING)).isFalse();
    }

    @Test
    @DisplayName("clientMessageId에 ' for key ' 구분자와 다른 제약 이름을 심어도 진짜 위반 제약으로 판정된다")
    void craftedClientMessageIdWithDelimiter_cannotSpoofTheDecision() {
        String spoof = "z' for key '" + ChatRoom.UK_BUYER_LISTING;
        chatMessageRepository.saveAndFlush(ChatMessage.write(10L, 20L, "안녕", spoof));

        Throwable error = catchThrowable(() -> chatMessageRepository.saveAndFlush(
                ChatMessage.write(10L, 20L, "또 안녕", spoof)));

        assertThat(error).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(UniqueViolations.violatedConstraint(error))
                .isEqualTo("chat_messages.uk_chat_messages_room_client_msg");
        assertThat(UniqueViolations.causedBy(error, ChatMessage.UK_ROOM_CLIENT_MSG)).isTrue();
        assertThat(UniqueViolations.causedBy(error, ChatRoom.UK_BUYER_LISTING)).isFalse();
    }
}
