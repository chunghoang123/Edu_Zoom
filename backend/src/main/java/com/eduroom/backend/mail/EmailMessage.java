package com.eduroom.backend.mail;

import java.time.LocalDateTime;

/** Bản ghi email lưu trong bộ nhớ đệm outbox khi chạy môi trường dev/test không bật SMTP. */
public record EmailMessage(
        String from,
        String to,
        String subject,
        String textBody,
        LocalDateTime sentAt
) {
}
