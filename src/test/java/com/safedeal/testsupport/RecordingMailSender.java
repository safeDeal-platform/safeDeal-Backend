package com.safedeal.testsupport;

import com.safedeal.global.mail.MailSender;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Primary
@Component
public class RecordingMailSender implements MailSender {

    public record SentMail(String to, String subject, String body) {
    }

    private final List<SentMail> sent = new ArrayList<>();

    @Override
    public synchronized void send(String to, String subject, String body) {
        sent.add(new SentMail(to, subject, body));
    }

    public synchronized void clear() {
        sent.clear();
    }

    public synchronized List<SentMail> sentTo(String email) {
        return sent.stream().filter(mail -> mail.to().equals(email)).toList();
    }

    public synchronized Optional<SentMail> lastTo(String email) {
        List<SentMail> matches = sentTo(email);
        return matches.isEmpty() ? Optional.empty() : Optional.of(matches.get(matches.size() - 1));
    }

    public synchronized String tokenFromLastMailTo(String email) {
        String body = lastTo(email)
                .orElseThrow(() -> new AssertionError(email + " 앞으로 발송된 메일이 없다"))
                .body();
        int marker = body.indexOf("?token=");
        if (marker < 0) {
            throw new AssertionError("메일 본문에 토큰 링크가 없다: " + body);
        }
        return body.substring(marker + "?token=".length()).trim();
    }
}
