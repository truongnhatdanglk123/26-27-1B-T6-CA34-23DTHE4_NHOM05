package massmailer.smtp;

import java.util.List;

/**
 * Một phản hồi SMTP (có thể nhiều dòng), ví dụ:
 * <pre>
 * 250-mock.smtp.local Hello
 * 250-SIZE 26214400
 * 250 AUTH PLAIN LOGIN
 * </pre>
 */
public record SmtpReply(int code, List<String> lines) {

    public String message() {
        return String.join(" | ", lines);
    }

    public boolean isPositive() {
        return code >= 200 && code < 400;
    }

    @Override
    public String toString() {
        return code + " " + message();
    }
}
