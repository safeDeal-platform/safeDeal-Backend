package com.safedeal.global.mail;

public interface MailSender {

    void send(String to, String subject, String body);
}
