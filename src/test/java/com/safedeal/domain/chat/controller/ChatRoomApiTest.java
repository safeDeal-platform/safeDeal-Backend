package com.safedeal.domain.chat.controller;

import com.safedeal.testsupport.IntegrationTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@AutoConfigureMockMvc
class ChatRoomApiTest extends IntegrationTestSupport {

    private static final String BODY = """
            {"listingId":"01J3ARSNIPCHATCONTRACT0002","lastReadMessageId":1}
            """;

    @Autowired
    MockMvc mockMvc;

    @ParameterizedTest
    @CsvSource({
            "POST, /api/chat/rooms",
            "PATCH, /api/chat/rooms/01J3ARSNIPCHATCONTRACT0001/read"})
    @DisplayName("로그인하지 않으면 채팅방 API는 모두 401(C005)이다")
    void anonymousIsUnauthorized(String method, String path) throws Exception {
        mockMvc.perform(request(HttpMethod.valueOf(method), path)
                        .contentType(MediaType.APPLICATION_JSON).content(BODY))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("C005"));
    }
}
