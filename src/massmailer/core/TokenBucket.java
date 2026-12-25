package massmailer.core;

import java.util.function.BooleanSupplier;

/**
 * Thuật toán Token Bucket điều tiết lưu lượng gửi.
 * <p>
 * - Thùng chứa tối đa {@code capacity} token, token được nạp đều với tốc độ
 *   {@code rpm/60} token mỗi giây.<br>
 * - Mỗi email cần 1 token mới được gửi; hết token thì luồng gửi phải chờ.<br>
 * - Dung lượng thùng nhỏ (≈ lượng token của 1 giây) → hạn chế gửi dồn (burst).
 * Tốc độ có thể thay đổi động bởi {@link CongestionController}.
 */
public class TokenBucket {

    private double tokens;
    private double capacity;
    private double ratePerMs;
    private long lastRefillNanos;

    public TokenBucket(double ratePerMinute) {
        setRatePerMinute(ratePerMinute);
        tokens = 1;
    }

    public synchronized void setRatePerMinute(double rpm) {
        refill();
        double r = Math.max(rpm, 0.1);
        ratePerMs = r / 60_000.0;
        capacity = Math.max(1.0, r / 60.0);
        tokens = Math.min(tokens, capacity);
    }

    public synchronized double getRatePerMinute() {
        return ratePerMs * 60_000.0;
    }

    public synchronized double getAvailableTokens() {
        refill();
        return tokens;
    }

    private void refill() {
        long now = System.nanoTime();
        if (lastRefillNanos == 0) {
            lastRefillNanos = now;
            return;
        }
        double elapsedMs = (now - lastRefillNanos) / 1_000_000.0;
        tokens = Math.min(capacity, tokens + elapsedMs * ratePerMs);
        lastRefillNanos = now;
    }

    /** Thử lấy 1 token ngay, không chờ. */
    public synchronized boolean tryAcquire() {
        refill();
        if (tokens >= 1) {
            tokens -= 1;
            return true;
        }
        return false;
    }

    /**
     * Chờ đến khi có token. Ngủ từng đoạn ngắn (≤200 ms) để phản ứng kịp khi tốc độ
     * thay đổi hoặc khi người dùng dừng chiến dịch.
     *
     * @return false nếu bị hủy (keepWaiting trả về false)
     */
    public boolean acquire(BooleanSupplier keepWaiting) throws InterruptedException {
        while (keepWaiting.getAsBoolean()) {
            long waitMs;
            synchronized (this) {
                refill();
                if (tokens >= 1) {
                    tokens -= 1;
                    return true;
                }
                waitMs = (long) Math.ceil((1 - tokens) / ratePerMs);
            }
            Thread.sleep(Math.max(1, Math.min(waitMs, 200)));
        }
        return false;
    }
}
