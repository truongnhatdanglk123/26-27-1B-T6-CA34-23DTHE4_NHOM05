package massmailer.smtp;

import java.io.IOException;

/**
 * Lỗi trong phiên SMTP. Mang theo mã phản hồi để thuật toán kiểm soát tắc nghẽn
 * phân loại:
 * <ul>
 *   <li>4xx: lỗi tạm thời (transient) → thử lại sau, có thể là dấu hiệu tắc nghẽn</li>
 *   <li>5xx: lỗi vĩnh viễn (permanent) → đánh dấu thất bại</li>
 *   <li>-1 : lỗi mạng / timeout / mất kết nối TCP → coi như tắc nghẽn</li>
 * </ul>
 */
public class SmtpException extends IOException {

    /** Giai đoạn trong phiên SMTP mà lỗi xảy ra. */
    public enum Stage { CONNECT, GREETING, EHLO, STARTTLS, AUTH, MAIL_FROM, RCPT_TO, DATA, QUIT }

    private final int code;
    private final Stage stage;

    public SmtpException(int code, String message, Stage stage) {
        this(code, message, stage, null);
    }

    public SmtpException(int code, String message, Stage stage, Throwable cause) {
        super(message, cause);
        this.code = code;
        this.stage = stage;
    }

    public int getCode() {
        return code;
    }

    public Stage getStage() {
        return stage;
    }

    /** Lỗi mạng (không có mã SMTP). */
    public boolean isNetworkError() {
        return code < 0;
    }

    /** Lỗi tạm thời 4xx. */
    public boolean isTransient() {
        return code >= 400 && code < 500;
    }

    /** Lỗi vĩnh viễn 5xx. */
    public boolean isPermanent() {
        return code >= 500;
    }

    /** Mã lỗi cho thấy server đang quá tải / giới hạn tốc độ. */
    public boolean isCongestionSignal() {
        return isNetworkError() || code == 421 || code == 450 || code == 451 || code == 452;
    }

    /** Lỗi ở giai đoạn thiết lập phiên (sai mật khẩu, server không hỗ trợ TLS...). */
    public boolean isSessionSetupFailure() {
        return isPermanent() && (stage == Stage.GREETING || stage == Stage.EHLO
                || stage == Stage.STARTTLS || stage == Stage.AUTH);
    }

    @Override
    public String toString() {
        return (code > 0 ? code + " " : "") + getMessage() + " [" + stage + "]";
    }
}
