package massmailer.mime;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

/**
 * Xây dựng thư theo chuẩn MIME (RFC 2045-2049, RFC 2047, RFC 5322):
 * <ul>
 *   <li>Header tiếng Việt mã hóa dạng encoded-word =?UTF-8?B?...?=</li>
 *   <li>Nội dung text/plain hoặc multipart/alternative (text + HTML), UTF-8, base64</li>
 *   <li>Tệp đính kèm trong multipart/mixed</li>
 * </ul>
 * Kết quả là chuỗi byte ASCII thuần, dòng kết thúc bằng CRLF – sẵn sàng gửi qua lệnh DATA.
 */
public final class MimeMessageBuilder {

    private static final String CRLF = "\r\n";

    /** Tệp đính kèm đã được mã hóa base64 sẵn (đọc 1 lần, dùng cho mọi thư). */
    public record Attachment(String fileName, String contentType, String base64Body, long size) {

        public static Attachment fromFile(File file) throws IOException {
            byte[] bytes = Files.readAllBytes(file.toPath());
            String type = Files.probeContentType(file.toPath());
            if (type == null) {
                type = "application/octet-stream";
            }
            return new Attachment(file.getName(), type, base64Lines(bytes), bytes.length);
        }
    }

    private MimeMessageBuilder() {
    }

    public static byte[] build(String fromEmail, String fromName, String toEmail, String toName,
                               String subject, String body, boolean html, List<Attachment> attachments) {
        StringBuilder sb = new StringBuilder(4096);
        String domain = fromEmail.contains("@") ? fromEmail.substring(fromEmail.indexOf('@') + 1) : "localhost";

        header(sb, "From", formatAddress(fromName, fromEmail));
        header(sb, "To", formatAddress(toName, toEmail));
        header(sb, "Subject", encodeHeader(subject));
        header(sb, "Date", ZonedDateTime.now().format(DateTimeFormatter.RFC_1123_DATE_TIME));
        header(sb, "Message-ID", "<" + UUID.randomUUID() + "@" + domain + ">");
        header(sb, "MIME-Version", "1.0");
        header(sb, "X-Mailer", "Java MassMailer 1.0 (Queue + Congestion Control)");

        boolean hasAttachments = attachments != null && !attachments.isEmpty();
        if (!hasAttachments) {
            appendBody(sb, body, html);
        } else {
            String boundary = boundary("mixed");
            header(sb, "Content-Type", "multipart/mixed; boundary=\"" + boundary + "\"");
            sb.append(CRLF).append("This is a multi-part message in MIME format.").append(CRLF);
            sb.append("--").append(boundary).append(CRLF);
            appendBody(sb, body, html);
            for (Attachment a : attachments) {
                sb.append("--").append(boundary).append(CRLF);
                String encodedName = encodeHeader(a.fileName());
                header(sb, "Content-Type", a.contentType() + "; name=\"" + encodedName + "\"");
                header(sb, "Content-Transfer-Encoding", "base64");
                header(sb, "Content-Disposition", "attachment; filename=\"" + encodedName + "\"");
                sb.append(CRLF).append(a.base64Body()).append(CRLF);
            }
            sb.append("--").append(boundary).append("--").append(CRLF);
        }
        return sb.toString().getBytes(StandardCharsets.US_ASCII);
    }

    /** Ghi header Content-Type của phần thân + dòng trống + nội dung. */
    private static void appendBody(StringBuilder sb, String body, boolean html) {
        if (!html) {
            textPart(sb, body, "plain");
            return;
        }
        String alt = boundary("alt");
        header(sb, "Content-Type", "multipart/alternative; boundary=\"" + alt + "\"");
        sb.append(CRLF);
        sb.append("--").append(alt).append(CRLF);
        textPart(sb, htmlToText(body), "plain");
        sb.append("--").append(alt).append(CRLF);
        textPart(sb, body, "html");
        sb.append("--").append(alt).append("--").append(CRLF);
    }

    private static void textPart(StringBuilder sb, String content, String subtype) {
        header(sb, "Content-Type", "text/" + subtype + "; charset=UTF-8");
        header(sb, "Content-Transfer-Encoding", "base64");
        sb.append(CRLF);
        sb.append(base64Lines(content.getBytes(StandardCharsets.UTF_8))).append(CRLF);
    }

    private static void header(StringBuilder sb, String name, String value) {
        sb.append(name).append(": ").append(value).append(CRLF);
    }

    /** Base64 chia dòng 76 ký tự, phân tách CRLF (RFC 2045). */
    static String base64Lines(byte[] data) {
        return Base64.getMimeEncoder(76, CRLF.getBytes(StandardCharsets.US_ASCII)).encodeToString(data);
    }

    private static String boundary(String tag) {
        return "----=_MassMailer_" + tag + "_" + UUID.randomUUID().toString().replace("-", "");
    }

    /**
     * Mã hóa header theo RFC 2047. Chuỗi ASCII giữ nguyên; chuỗi có dấu được tách thành
     * nhiều encoded-word (mỗi từ ≤ 75 ký tự) và gập dòng (folding).
     */
    public static String encodeHeader(String text) {
        if (text == null) {
            return "";
        }
        if (isPlainAscii(text)) {
            return text;
        }
        StringBuilder out = new StringBuilder();
        StringBuilder chunk = new StringBuilder();
        int chunkBytes = 0;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            String ch = new String(Character.toChars(cp));
            int len = ch.getBytes(StandardCharsets.UTF_8).length;
            if (chunkBytes + len > 45) {
                appendEncodedWord(out, chunk.toString());
                chunk.setLength(0);
                chunkBytes = 0;
            }
            chunk.append(ch);
            chunkBytes += len;
            i += Character.charCount(cp);
        }
        if (!chunk.isEmpty()) {
            appendEncodedWord(out, chunk.toString());
        }
        return out.toString();
    }

    private static void appendEncodedWord(StringBuilder out, String part) {
        if (!out.isEmpty()) {
            out.append(CRLF).append(' ');
        }
        out.append("=?UTF-8?B?")
                .append(Base64.getEncoder().encodeToString(part.getBytes(StandardCharsets.UTF_8)))
                .append("?=");
    }

    private static boolean isPlainAscii(String s) {
        if (s.contains("=?")) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 32 || c > 126) {
                return false;
            }
        }
        return true;
    }

    public static String formatAddress(String name, String email) {
        if (name == null || name.isBlank()) {
            return "<" + email + ">";
        }
        if (isPlainAscii(name)) {
            return "\"" + name.replace("\\", "\\\\").replace("\"", "\\\"") + "\" <" + email + ">";
        }
        return encodeHeader(name) + " <" + email + ">";
    }

    /** Chuyển HTML sang văn bản thuần để làm phần text/plain thay thế. */
    public static String htmlToText(String html) {
        String s = html.replaceAll("(?is)<(script|style)[^>]*>.*?</\\1>", "")
                .replaceAll("(?i)<br\\s*/?>", "\n")
                .replaceAll("(?i)</(p|div|h[1-6]|li|tr)>", "\n")
                .replaceAll("<[^>]+>", "")
                .replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&");
        return s.replaceAll("[ \\t]+\n", "\n").replaceAll("\n{3,}", "\n\n").trim();
    }
}
