package com.eduroom.backend.mail;

import java.util.List;

/** Cổng gửi email giao dịch (đặt lại mật khẩu, lời mời tổ chức, thông báo lịch học). */
public interface EmailService {

    void sendEmail(String to, String subject, String textBody);

    List<EmailMessage> getRecentDevOutbox();
}
