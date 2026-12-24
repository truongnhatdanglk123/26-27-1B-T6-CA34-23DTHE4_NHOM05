package massmailer.smtp;

/**
 * Cấu hình kết nối tới SMTP Server (thật hoặc giả lập).
 */
public class SmtpConfig {

    /** Chế độ bảo mật đường truyền. */
    public enum Security {
        NONE("Không mã hóa (plain TCP)"),
        STARTTLS("STARTTLS (cổng 587)"),
        SSL_TLS("SSL/TLS ngầm định (cổng 465)");

        private final String label;

        Security(String label) {
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    public String host = "localhost";
    public int port = 2525;
    public Security security = Security.NONE;
    public String username = "";
    public String password = "";
    public String fromEmail = "";
    public String fromName = "";
    public int timeoutMs = 15000;
    /** Bỏ qua kiểm tra chứng chỉ (chỉ dùng cho môi trường thử nghiệm). */
    public boolean trustAllCertificates = false;

    public boolean hasAuth() {
        return username != null && !username.isBlank();
    }

    @Override
    public String toString() {
        return host + ":" + port + " [" + security.name() + "]";
    }
}
