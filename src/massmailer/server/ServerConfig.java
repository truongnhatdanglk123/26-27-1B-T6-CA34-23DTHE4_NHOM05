package massmailer.server;

/** Cấu hình SMTP Server giả lập – các trường volatile để thay đổi trực tiếp khi đang chạy. */
public class ServerConfig {

    /** Hành vi khi client vượt giới hạn tốc độ. */
    public enum OverloadMode {
        REJECT_450("450 - Tạm từ chối thư (giữ kết nối)"),
        CLOSE_421("421 - Dịch vụ không khả dụng (đóng kết nối)");

        private final String label;

        OverloadMode(String label) {
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    public volatile int port = 2525;
    public volatile String hostname = "mock.smtp.local";
    /** Số thư tối đa mỗi phút cho mỗi IP client (0 = không giới hạn). */
    public volatile int ratePerMinute = 30;
    /** Cửa sổ trượt dùng để đo tốc độ (giây). */
    public volatile int windowSeconds = 10;
    public volatile OverloadMode overloadMode = OverloadMode.REJECT_450;
    /** Số kết nối đồng thời tối đa; vượt quá trả 421 ngay khi chào. */
    public volatile int maxConnections = 10;
    /** Xác suất (%) trả lỗi ngẫu nhiên 451 – giả lập server chập chờn. */
    public volatile double randomFailPercent = 0;
    /** Độ trễ nhân tạo (ms) khi xử lý DATA – giả lập server chậm/nghẽn. */
    public volatile int processingDelayMs = 0;
    public volatile boolean requireAuth = false;
    public volatile String username = "test";
    public volatile String password = "test";
    public volatile boolean saveMessages = true;
    public volatile String mailboxDir = "mailbox";
    public volatile String logFile = "logs/server.log";
    /** Ghi toàn bộ hội thoại lệnh/phản hồi ra log. */
    public volatile boolean verbose = false;
    public volatile int maxMessageBytes = 25 * 1024 * 1024;
}
