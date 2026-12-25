package massmailer.model;

import java.util.concurrent.Delayed;
import java.util.concurrent.TimeUnit;

/**
 * Một đơn vị công việc trong hàng đợi: gửi 1 email tới 1 người nhận.
 * Cài đặt {@link Delayed} để dùng trực tiếp trong Retry Queue (DelayQueue):
 * thư bị tạm hoãn chỉ được lấy ra khi đã hết thời gian chờ backoff.
 */
public class EmailJob implements Delayed {

    private final int id;
    private final Recipient recipient;

    private volatile JobStatus status = JobStatus.PENDING;
    private volatile int attempts;
    private volatile int lastCode;
    private volatile String lastMessage = "";
    private volatile long latencyMs = -1;
    private volatile long updatedAt = System.currentTimeMillis();
    private volatile long nextAttemptAt;

    public EmailJob(int id, Recipient recipient) {
        this.id = id;
        this.recipient = recipient;
    }

    public synchronized void markSending() {
        status = JobStatus.SENDING;
        attempts++;
        touch();
    }

    public synchronized void markSuccess(int code, String message, long latency) {
        status = JobStatus.SUCCESS;
        update(code, message, latency);
    }

    public synchronized void markDeferred(int code, String message, long latency, long retryDelayMs) {
        status = JobStatus.DEFERRED;
        nextAttemptAt = System.currentTimeMillis() + retryDelayMs;
        update(code, message, latency);
    }

    public synchronized void markFailed(int code, String message, long latency) {
        status = JobStatus.FAILED;
        update(code, message, latency);
    }

    /** Trả về trạng thái chờ (dùng khi dừng giữa chừng). */
    public synchronized void markPendingAgain() {
        if (status == JobStatus.SENDING) {
            status = attempts > 1 ? JobStatus.DEFERRED : JobStatus.PENDING;
            if (attempts > 0) {
                attempts--;
            }
            touch();
        }
    }

    private void update(int code, String message, long latency) {
        lastCode = code;
        lastMessage = message == null ? "" : message;
        latencyMs = latency;
        touch();
    }

    private void touch() {
        updatedAt = System.currentTimeMillis();
    }

    public int getId() {
        return id;
    }

    public Recipient getRecipient() {
        return recipient;
    }

    public JobStatus getStatus() {
        return status;
    }

    public int getAttempts() {
        return attempts;
    }

    public int getLastCode() {
        return lastCode;
    }

    public String getLastMessage() {
        return lastMessage;
    }

    public long getLatencyMs() {
        return latencyMs;
    }

    public long getUpdatedAt() {
        return updatedAt;
    }

    public long getNextAttemptAt() {
        return nextAttemptAt;
    }

    public boolean isDone() {
        return status == JobStatus.SUCCESS || status == JobStatus.FAILED;
    }

    @Override
    public long getDelay(TimeUnit unit) {
        return unit.convert(nextAttemptAt - System.currentTimeMillis(), TimeUnit.MILLISECONDS);
    }

    @Override
    public int compareTo(Delayed o) {
        return Long.compare(getDelay(TimeUnit.MILLISECONDS), o.getDelay(TimeUnit.MILLISECONDS));
    }
}
