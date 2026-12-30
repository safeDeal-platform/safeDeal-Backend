package com.safedeal.global.mail;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

public final class MailDispatch {

    private MailDispatch() {
    }

    public static void afterCommit(MailSender mailSender, String to, String subject, String body) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            mailSender.send(to, subject, body);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                mailSender.send(to, subject, body);
            }
        });
    }
}
