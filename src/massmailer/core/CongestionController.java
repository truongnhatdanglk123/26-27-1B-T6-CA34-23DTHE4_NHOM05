package massmailer.core;

import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Bộ kiểm soát tắc nghẽn phía Client, lấy cảm hứng từ AIMD của TCP:
 * <ul>
 *   <li><b>Multiplicative Decrease</b>: nhận mã 421/450/451/452 hoặc lỗi mạng/timeout →
 *       giảm tốc độ (RPM) còn một nửa.</li>
 *   <li><b>Exponential Backoff</b>: đồng thời tạm dừng toàn bộ việc gửi trong
 *       base·2<sup>k-1</sup> ms (k = số lần nghẽn liên tiếp) + jitter ngẫu nhiên.</li>
 *   <li><b>Additive Increase</b>: cứ mỗi N thư thành công liên tiếp → tăng RPM thêm một
 *       bước cố định cho tới ngưỡng an toàn do người dùng cấu hình.</li>
 *   <li><b>Phát hiện độ trễ cao</b>: độ trễ trung bình trượt (EWMA) vượt ngưỡng →
 *       giảm nhẹ tốc độ (×0.75) trước khi server thực sự từ chối.</li>
 * </ul>
 */
public class CongestionController {

    public enum State {
        NORMAL("Ổn định"),
        BACKOFF("Tắc nghẽn - Backoff"),
        RECOVERY("Phục hồi - Additive Increase");

        private final String label;

        State(String label) {
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    private static final double DECREASE_FACTOR = 0.5;
    private static final double LATENCY_DECREASE_FACTOR = 0.75;
    private static final double EWMA_ALPHA = 0.2;

    private final TokenBucket bucket;
    private final Consumer<String> eventLog;

    private double maxRpm;
    private double minRpm;
    private double currentRpm;
    private double additiveStep;
    private int successesPerStep = 5;
    private long latencyThresholdMs;
    private long baseBackoffMs = 2_000;
    private long maxBackoffMs = 60_000;

    private int consecutiveCongestion;
    private int successStreak;
    private long pauseUntil;
    private long lastDecreaseAt;
    private double ewmaLatency;
    private long congestionEvents;
    private State state = State.NORMAL;

    public CongestionController(TokenBucket bucket, double maxRpm, double minRpm,
                                long latencyThresholdMs, Consumer<String> eventLog) {
        this.bucket = bucket;
        this.eventLog = eventLog == null ? s -> { } : eventLog;
        this.maxRpm = maxRpm;
        this.minRpm = Math.min(minRpm, maxRpm);
        this.latencyThresholdMs = latencyThresholdMs;
        this.additiveStep = Math.max(1, maxRpm * 0.1);
        this.currentRpm = maxRpm;
        bucket.setRatePerMinute(currentRpm);
    }

    /** Gọi khi một thư được server chấp nhận (250). */
    public synchronized void onSuccess(long latencyMs) {
        ewmaLatency = (ewmaLatency == 0) ? latencyMs : (1 - EWMA_ALPHA) * ewmaLatency + EWMA_ALPHA * latencyMs;
        consecutiveCongestion = 0;
        long now = System.currentTimeMillis();

        if (latencyThresholdMs > 0 && ewmaLatency > latencyThresholdMs) {
            if (now - lastDecreaseAt > 5_000) {
                double old = currentRpm;
                currentRpm = Math.max(minRpm, currentRpm * LATENCY_DECREASE_FACTOR);
                lastDecreaseAt = now;
                successStreak = 0;
                state = State.BACKOFF;
                apply();
                eventLog.accept(String.format("Độ trễ cao (EWMA %.0f ms > %d ms) → giảm tốc %.1f → %.1f email/phút",
                        ewmaLatency, latencyThresholdMs, old, currentRpm));
            }
            return;
        }

        successStreak++;
        if (currentRpm < maxRpm) {
            if (state == State.BACKOFF && now >= pauseUntil) {
                state = State.RECOVERY;
            }
            if (successStreak >= successesPerStep) {
                successStreak = 0;
                currentRpm = Math.min(maxRpm, currentRpm + additiveStep);
                apply();
                if (currentRpm >= maxRpm) {
                    state = State.NORMAL;
                    eventLog.accept(String.format("Đường truyền ổn định → đã phục hồi tốc độ tối đa %.1f email/phút", currentRpm));
                } else {
                    state = State.RECOVERY;
                }
            }
        } else {
            state = State.NORMAL;
        }
    }

    /**
     * Gọi khi nhận tín hiệu tắc nghẽn (421/450/451/452, timeout, mất kết nối).
     *
     * @return thời gian tạm dừng toàn cục (ms) đã áp dụng
     */
    public synchronized long onCongestion(int code) {
        congestionEvents++;
        consecutiveCongestion++;
        successStreak = 0;

        long backoff = Math.min(maxBackoffMs, baseBackoffMs << Math.min(consecutiveCongestion - 1, 10));
        backoff += (long) (backoff * 0.2 * ThreadLocalRandom.current().nextDouble()); // jitter
        long now = System.currentTimeMillis();
        pauseUntil = Math.max(pauseUntil, now + backoff);

        // Nhiều luồng có thể cùng nhận lỗi trong 1 sự kiện nghẽn → chỉ giảm 1 lần mỗi giây
        if (now - lastDecreaseAt > 1_000) {
            double old = currentRpm;
            currentRpm = Math.max(minRpm, currentRpm * DECREASE_FACTOR);
            lastDecreaseAt = now;
            apply();
            eventLog.accept(String.format("Tắc nghẽn (mã %s, lần %d liên tiếp) → giảm tốc %.1f → %.1f email/phút, tạm dừng %d ms",
                    code > 0 ? String.valueOf(code) : "mạng", consecutiveCongestion, old, currentRpm, backoff));
        }
        state = State.BACKOFF;
        return backoff;
    }

    /**
     * Chặn luồng gửi cho tới khi: (1) hết thời gian backoff toàn cục và (2) lấy được token.
     */
    public boolean awaitClearance(BooleanSupplier keepGoing) throws InterruptedException {
        while (true) {
            if (!keepGoing.getAsBoolean()) {
                return false;
            }
            long wait;
            synchronized (this) {
                wait = pauseUntil - System.currentTimeMillis();
            }
            if (wait <= 0) {
                break;
            }
            Thread.sleep(Math.min(wait, 200));
        }
        return bucket.acquire(keepGoing);
    }

    private void apply() {
        bucket.setRatePerMinute(currentRpm);
    }

    // --------------------------------------------------------- cấu hình động

    public synchronized void setMaxRpm(double v) {
        maxRpm = Math.max(1, v);
        additiveStep = Math.max(1, maxRpm * 0.1);
        if (minRpm > maxRpm) {
            minRpm = maxRpm;
        }
        if (currentRpm > maxRpm || state == State.NORMAL) {
            currentRpm = Math.min(currentRpm, maxRpm);
            if (state == State.NORMAL) {
                currentRpm = maxRpm;
            }
            apply();
        }
    }

    public synchronized void setMinRpm(double v) {
        minRpm = Math.max(0.5, Math.min(v, maxRpm));
    }

    public synchronized void setLatencyThresholdMs(long v) {
        latencyThresholdMs = v;
    }

    public synchronized void setSuccessesPerStep(int n) {
        successesPerStep = Math.max(1, n);
    }

    public synchronized void setBackoffRange(long baseMs, long maxMs) {
        baseBackoffMs = Math.max(100, baseMs);
        maxBackoffMs = Math.max(baseBackoffMs, maxMs);
    }

    // ---------------------------------------------------------------- getters

    public synchronized double getCurrentRpm() {
        return currentRpm;
    }

    public synchronized double getMaxRpm() {
        return maxRpm;
    }

    public synchronized State getState() {
        return state;
    }

    public synchronized long getPauseRemainingMs() {
        return Math.max(0, pauseUntil - System.currentTimeMillis());
    }

    public synchronized double getEwmaLatency() {
        return ewmaLatency;
    }

    public synchronized long getCongestionEvents() {
        return congestionEvents;
    }
}
