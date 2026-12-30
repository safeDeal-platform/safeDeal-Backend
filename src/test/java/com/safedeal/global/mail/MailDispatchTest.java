package com.safedeal.global.mail;

import com.safedeal.testsupport.IntegrationTestSupport;
import com.safedeal.testsupport.RecordingMailSender;
import com.safedeal.testsupport.RecordingMailSender.SentMail;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;

class MailDispatchTest extends IntegrationTestSupport {

    private static final String TO = "minsu@test.com";
    private static final SentMail MAIL = new SentMail(TO, "제목", "본문");

    @Autowired
    TransactionTemplate transactionTemplate;

    @Autowired
    RecordingMailSender mailSender;

    @BeforeEach
    void clearMails() {
        mailSender.clear();
    }

    @Test
    @DisplayName("메일은 저장이 확정(커밋)된 뒤에만 나간다 (AUTH-6·AUTH-7, AUTH-M41)")
    void sendsOnlyAfterCommit() {
        transactionTemplate.executeWithoutResult(status -> {
            dispatch();
            assertThat(mailSender.sentTo(TO)).isEmpty();
        });

        assertThat(mailSender.sentTo(TO)).containsExactly(MAIL);
    }

    @Test
    @DisplayName("저장이 취소(롤백)되면 열리지 않는 링크가 나가지 않도록 메일도 보내지 않는다 (AUTH-6·AUTH-7, AUTH-M41)")
    void sendsNothingWhenRolledBack() {
        transactionTemplate.executeWithoutResult(status -> {
            dispatch();
            status.setRollbackOnly();
        });

        assertThat(mailSender.sentTo(TO)).isEmpty();
    }

    @Test
    @DisplayName("트랜잭션 밖에서 부르면 메일을 바로 보낸다 (AUTH-6·AUTH-7)")
    void sendsImmediatelyWithoutTransaction() {
        dispatch();

        assertThat(mailSender.sentTo(TO)).containsExactly(MAIL);
    }

    private void dispatch() {
        MailDispatch.afterCommit(mailSender, MAIL.to(), MAIL.subject(), MAIL.body());
    }
}
