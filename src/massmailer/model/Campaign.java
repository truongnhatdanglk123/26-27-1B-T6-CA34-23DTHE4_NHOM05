package massmailer.model;

import massmailer.mime.MimeMessageBuilder;
import massmailer.smtp.SmtpConfig;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Một chiến dịch gửi thư: tiêu đề, nội dung mẫu, tệp đính kèm. */
public class Campaign {

    private final String subjectTemplate;
    private final String bodyTemplate;
    private final boolean html;
    private final List<MimeMessageBuilder.Attachment> attachments;

    public Campaign(String subjectTemplate, String bodyTemplate, boolean html,
                    List<MimeMessageBuilder.Attachment> attachments) {
        this.subjectTemplate = subjectTemplate;
        this.bodyTemplate = bodyTemplate;
        this.html = html;
        this.attachments = attachments == null ? List.of() : Collections.unmodifiableList(attachments);
    }

    /** Tạo chiến dịch, đọc và mã hóa base64 các tệp đính kèm một lần duy nhất. */
    public static Campaign create(String subject, String body, boolean html, List<File> files) throws IOException {
        List<MimeMessageBuilder.Attachment> list = new ArrayList<>();
        for (File f : files) {
            list.add(MimeMessageBuilder.Attachment.fromFile(f));
        }
        return new Campaign(subject, body, html, list);
    }

    /** Sinh nội dung MIME đã cá nhân hóa cho một người nhận. */
    public byte[] render(SmtpConfig cfg, Recipient r) {
        return MimeMessageBuilder.build(cfg.fromEmail, cfg.fromName, r.getEmail(), r.getName(),
                r.personalize(subjectTemplate, false), r.personalize(bodyTemplate, html), html, attachments);
    }

    public String getSubjectTemplate() {
        return subjectTemplate;
    }

    public String getBodyTemplate() {
        return bodyTemplate;
    }

    public boolean isHtml() {
        return html;
    }

    public List<MimeMessageBuilder.Attachment> getAttachments() {
        return attachments;
    }
}
