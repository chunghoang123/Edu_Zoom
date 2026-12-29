package com.eduroom.backend.mail;

import com.eduroom.backend.config.BackendProperties;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

/**
 * Triển khai {@link EmailService}:
 * - Khi {@code eduroom.mail.enabled=true}: gửi thật qua {@link JavaMailSender}.
 * - Khi {@code eduroom.mail.enabled=false} (mặc định dev/test): ghi log và giữ tối đa 100 email
 *   gần nhất trong bộ nhớ để kiểm thử / tra cứu cục bộ.
 */
@Service
public class SmtpOrLogEmailService implements EmailService {

    private static final Logger log = LoggerFactory.getLogger(SmtpOrLogEmailService.class);
    private static final int MAX_OUTBOX_SIZE = 100;

    private final BackendProperties properties;
    private final ObjectProvider<JavaMailSender> mailSenderProvider;
    private final ConcurrentLinkedDeque<EmailMessage> devOutbox = new ConcurrentLinkedDeque<>();

    public SmtpOrLogEmailService(BackendProperties properties,
                                 ObjectProvider<JavaMailSender> mailSenderProvider) {
        this.properties = properties;
        this.mailSenderProvider = mailSenderProvider;
    }

    @Override
    public void sendEmail(String to, String subject, String textBody) {
        if (to == null || to.isBlank()) {
            return;
        }
        String from = properties.getMail().getFrom();
        if (from == null || from.isBlank()) {
            from = "no-reply@eduroom.vn";
        }
        EmailMessage record = new EmailMessage(from, to.trim(),
                subject == null ? "" : subject,
                textBody == null ? "" : textBody,
                LocalDateTime.now());

        if (properties.getMail().isEnabled()) {
            JavaMailSender sender = mailSenderProvider.getIfAvailable();
            if (sender != null) {
                SimpleMailMessage msg = new SimpleMailMessage();
                msg.setFrom(record.from());
                msg.setTo(record.to());
                msg.setSubject(record.subject());
                msg.setText(record.textBody());
                sender.send(msg);
                return;
            }
            log.warn("eduroom.mail.enabled=true nhưng không có JavaMailSender khả dụng; chuyển sang lưu dev outbox.");
        }

        recordInOutbox(record);
        log.info("[DEV-EMAIL] To={} | Subject={}", record.to(), record.subject());
    }

    @Override
    public List<EmailMessage> getRecentDevOutbox() {
        return List.copyOf(new ArrayList<>(devOutbox));
    }

    public void clearDevOutbox() {
        devOutbox.clear();
    }

    private void recordInOutbox(EmailMessage message) {
        devOutbox.addFirst(message);
        while (devOutbox.size() > MAX_OUTBOX_SIZE) {
            devOutbox.pollLast();
        }
    }
}
