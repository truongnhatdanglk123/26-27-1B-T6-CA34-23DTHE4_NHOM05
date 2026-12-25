package massmailer.core;

import massmailer.model.EmailJob;

import java.util.concurrent.DelayQueue;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.TimeUnit;

/**
 * Hệ thống hàng đợi 2 tầng:
 * <ul>
 *   <li><b>Main Queue</b> (FIFO – LinkedBlockingDeque): thư mới chờ gửi theo thứ tự nhập.</li>
 *   <li><b>Retry Queue</b> (DelayQueue): thư lỗi tạm thời, chỉ "chín" khi hết thời gian backoff.</li>
 * </ul>
 * Khi lấy việc, thư retry đã đến hạn được ưu tiên trước để không bị "đói".
 * Các cấu trúc trên đều thread-safe nên nhiều luồng gửi có thể dùng chung.
 */
public class MailQueue {

    private final LinkedBlockingDeque<EmailJob> mainQueue = new LinkedBlockingDeque<>();
    private final DelayQueue<EmailJob> retryQueue = new DelayQueue<>();

    public void enqueue(EmailJob job) {
        mainQueue.offerLast(job);
    }

    public void scheduleRetry(EmailJob job) {
        retryQueue.offer(job);
    }

    /** Trả thư về đầu hàng đợi (lấy ra nhưng chưa kịp gửi). */
    public void returnToFront(EmailJob job) {
        mainQueue.offerFirst(job);
    }

    /**
     * Lấy việc tiếp theo: ưu tiên thư retry đã đến hạn, sau đó tới hàng đợi chính.
     *
     * @return null nếu hết thời gian chờ mà không có việc
     */
    public EmailJob poll(long timeoutMs) throws InterruptedException {
        EmailJob job = retryQueue.poll();
        if (job != null) {
            return job;
        }
        return mainQueue.pollFirst(timeoutMs, TimeUnit.MILLISECONDS);
    }

    public int mainSize() {
        return mainQueue.size();
    }

    public int retrySize() {
        return retryQueue.size();
    }

    public void clear() {
        mainQueue.clear();
        retryQueue.clear();
    }
}
