package massmailer.core;

import massmailer.model.Campaign;
import massmailer.model.EmailJob;
import massmailer.model.JobStatus;
import massmailer.smtp.SmtpClient;
import massmailer.smtp.SmtpConfig;
import massmailer.smtp.SmtpException;
import massmailer.smtp.SmtpReply;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Bộ máy gửi thư đa luồng.
 *
 * <pre>
 *  [Main Queue FIFO] ─┐
 *                     ├─► Worker 1..N ─► awaitClearance() ─► SMTP session ─► Server
 *  [Retry DelayQueue]─┘        ▲            (Backoff + Token Bucket)        │
 *                              └──── 4xx / timeout: CongestionController ◄──┘
 * </pre>
 * Mỗi worker giữ 1 kết nối SMTP riêng và tái sử dụng cho nhiều thư.
 */
public class MailEngine {

    /** Tham số vận hành. */
    public static class Settings {
        public int threads = 3;
        public double maxRpm = 60;
        public double minRpm = 6;
        public int maxAttempts = 5;
        public int messagesPerConnection = 50;
        public long latencyThresholdMs = 3000;
        public long retryBaseMs = 5_000;
        public long retryMaxMs = 120_000;
        public long backoffBaseMs = 2_000;
        public long backoffMaxMs = 60_000;
        public int successesPerIncrease = 5;
        public boolean traceSmtp = false;
    }

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final SmtpConfig smtp;
    private final Campaign campaign;
    private final Settings settings;
    private final EngineListener listener;
    private final List<EmailJob> jobs;

    private final MailQueue queue = new MailQueue();
    private final TokenBucket bucket;
    private final CongestionController controller;

    private final AtomicBoolean running = new AtomicBoolean();
    private final AtomicBoolean paused = new AtomicBoolean();
    private final AtomicBoolean finished = new AtomicBoolean();
    private final AtomicInteger successCount = new AtomicInteger();
    private final AtomicInteger failedCount = new AtomicInteger();
    private final AtomicInteger retryCount = new AtomicInteger();
    private final AtomicInteger sentSample = new AtomicInteger();
    private final AtomicInteger errorSample = new AtomicInteger();
    private final AtomicLong totalLatency = new AtomicLong();

    private ExecutorService pool;
    private volatile long startedAt;
    private volatile long endedAt;
    private volatile String stopReason = "";

    public MailEngine(SmtpConfig smtp, Campaign campaign, List<EmailJob> jobs,
                      Settings settings, EngineListener listener) {
        this.smtp = smtp;
        this.campaign = campaign;
        this.jobs = Collections.unmodifiableList(new ArrayList<>(jobs));
        this.settings = settings;
        this.listener = listener == null ? new EngineListener() { } : listener;
        this.bucket = new TokenBucket(settings.maxRpm);
        this.controller = new CongestionController(bucket, settings.maxRpm, settings.minRpm,
                settings.latencyThresholdMs, this::log);
        controller.setBackoffRange(settings.backoffBaseMs, settings.backoffMaxMs);
        controller.setSuccessesPerStep(settings.successesPerIncrease);
    }

    // ------------------------------------------------------------ điều khiển

    public void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        startedAt = System.currentTimeMillis();
        for (EmailJob job : jobs) {
            if (!job.isDone()) {
                queue.enqueue(job);
            }
        }
        log(String.format("Bắt đầu chiến dịch: %d thư, %d luồng, tối đa %.0f email/phút, server %s",
                jobs.size(), settings.threads, settings.maxRpm, smtp));

        pool = Executors.newFixedThreadPool(settings.threads + 1, r -> {
            Thread t = new Thread(r);
            t.setDaemon(true);
            return t;
        });
        for (int i = 1; i <= settings.threads; i++) {
            final int id = i;
            pool.submit(() -> workerLoop(id));
        }
        pool.submit(this::monitorLoop);
    }

    public void pause() {
        paused.set(true);
        log("Đã tạm dừng chiến dịch.");
    }

    public void resume() {
        paused.set(false);
        log("Tiếp tục gửi.");
    }

    public void stop() {
        if (running.compareAndSet(true, false)) {
            stopReason = "Người dùng dừng";
            log("Đang dừng chiến dịch...");
        }
    }

    public boolean isRunning() {
        return running.get();
    }

    public boolean isPaused() {
        return paused.get();
    }

    public boolean isFinished() {
        return finished.get();
    }

    // --------------------------------------------------------------- luồng

    private void monitorLoop() {
        Thread.currentThread().setName("Engine-Monitor");
        try {
            while (running.get()) {
                if (successCount.get() + failedCount.get() >= jobs.size()) {
                    running.set(false);
                    stopReason = "Hoàn tất";
                    break;
                }
                Thread.sleep(200);
            }
            pool.shutdown();
            pool.awaitTermination(30, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        finish();
    }

    private void finish() {
        if (!finished.compareAndSet(false, true)) {
            return;
        }
        endedAt = System.currentTimeMillis();
        for (EmailJob j : jobs) {
            j.markPendingAgain();
        }
        String summary = buildSummary();
        log("Kết thúc (" + stopReason + "). " + summary);
        listener.onFinished(summary);
    }

    private void workerLoop(int id) {
        Thread.currentThread().setName("Sender-" + id);
        SmtpClient client = null;
        int sentOnConnection = 0;
        try {
            while (running.get()) {
                if (paused.get()) {
                    Thread.sleep(200);
                    continue;
                }
                EmailJob job = queue.poll(200);
                if (job == null) {
                    continue;
                }
                // Chờ hết backoff toàn cục + lấy token (điều tiết tốc độ)
                if (!controller.awaitClearance(() -> running.get() && !paused.get())) {
                    queue.returnToFront(job);
                    continue;
                }

                job.markSending();
                listener.onJobUpdated(job);
                long start = System.nanoTime();
                try {
                    if (client == null || !client.isConnected()
                            || sentOnConnection >= settings.messagesPerConnection) {
                        if (client != null) {
                            client.quit();
                        }
                        client = new SmtpClient(smtp, settings.traceSmtp ? m -> log("[T" + id + "] " + m) : null);
                        client.connect();
                        sentOnConnection = 0;
                    }
                    byte[] data = campaign.render(smtp, job.getRecipient());
                    SmtpReply reply = client.sendMail(smtp.fromEmail, job.getRecipient().getEmail(), data);
                    sentOnConnection++;

                    long latency = elapsedMs(start);
                    job.markSuccess(reply.code(), reply.message(), latency);
                    successCount.incrementAndGet();
                    sentSample.incrementAndGet();
                    totalLatency.addAndGet(latency);
                    controller.onSuccess(latency);
                } catch (SmtpException e) {
                    if (client != null && !client.isConnected()) {
                        client = null;
                    }
                    handleError(job, e, elapsedMs(start));
                } catch (RuntimeException e) {
                    if (client != null) {
                        client.close();
                        client = null;
                    }
                    handleError(job, new SmtpException(-1, e.toString(), SmtpException.Stage.DATA, e), elapsedMs(start));
                }
                listener.onJobUpdated(job);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            if (client != null) {
                client.quit();
            }
        }
    }

    private void handleError(EmailJob job, SmtpException e, long latency) {
        errorSample.incrementAndGet();
        int code = e.getCode();
        String msg = e.getMessage();

        if (e.isTransient() || e.isNetworkError()) {
            if (e.isCongestionSignal()) {
                controller.onCongestion(code);
            }
            if (job.getAttempts() >= settings.maxAttempts) {
                job.markFailed(code, "Hết " + settings.maxAttempts + " lần thử: " + msg, latency);
                failedCount.incrementAndGet();
                log("✖ " + job.getRecipient().getEmail() + " thất bại sau " + job.getAttempts() + " lần: " + msg);
            } else {
                long delay = retryDelay(job.getAttempts());
                job.markDeferred(code, msg, latency, delay);
                retryCount.incrementAndGet();
                queue.scheduleRetry(job);
                log(String.format("↻ %s tạm hoãn (%s %s) → thử lại lần %d sau %.1f s",
                        job.getRecipient().getEmail(), code > 0 ? code : "NET", msg,
                        job.getAttempts() + 1, delay / 1000.0));
            }
        } else {
            job.markFailed(code, msg, latency);
            failedCount.incrementAndGet();
            log("✖ " + job.getRecipient().getEmail() + " lỗi vĩnh viễn " + code + ": " + msg);
            if (e.isSessionSetupFailure()) {
                stopReason = "Lỗi thiết lập phiên SMTP: " + e;
                log("Dừng chiến dịch vì lỗi cấu hình/xác thực: " + e);
                running.set(false);
            }
        }
    }

    /** Backoff riêng cho từng thư: base·2^(n-1), có trần và jitter ±20%. */
    private long retryDelay(int attempts) {
        long d = Math.min(settings.retryMaxMs, settings.retryBaseMs << Math.min(attempts - 1, 12));
        double jitter = 0.8 + 0.4 * ThreadLocalRandom.current().nextDouble();
        return (long) (d * jitter);
    }

    private static long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }

    private void log(String msg) {
        listener.onLog("[" + LocalTime.now().format(TIME) + "] " + msg);
    }

    // ---------------------------------------------------------- thống kê

    public Map<JobStatus, Integer> countByStatus() {
        Map<JobStatus, Integer> map = new EnumMap<>(JobStatus.class);
        for (JobStatus s : JobStatus.values()) {
            map.put(s, 0);
        }
        for (EmailJob j : jobs) {
            map.merge(j.getStatus(), 1, Integer::sum);
        }
        return map;
    }

    /** Số thư gửi thành công kể từ lần gọi trước (dùng để vẽ biểu đồ). */
    public int drainSentSample() {
        return sentSample.getAndSet(0);
    }

    public int drainErrorSample() {
        return errorSample.getAndSet(0);
    }

    public String buildSummary() {
        long elapsed = Math.max(1, (endedAt > 0 ? endedAt : System.currentTimeMillis()) - startedAt);
        int ok = successCount.get();
        int fail = failedCount.get();
        double rate = (ok + fail) == 0 ? 0 : ok * 100.0 / (ok + fail);
        return String.format("Tổng %d | Thành công %d | Thất bại %d | Tỷ lệ %.1f%% | Lượt retry %d | "
                        + "Sự kiện tắc nghẽn %d | Thời gian %.1f s | Tốc độ TB %.1f email/phút | Độ trễ TB %.0f ms",
                jobs.size(), ok, fail, rate, retryCount.get(), controller.getCongestionEvents(),
                elapsed / 1000.0, ok * 60_000.0 / elapsed, getAverageLatency());
    }

    public double getAverageLatency() {
        int ok = successCount.get();
        return ok == 0 ? 0 : (double) totalLatency.get() / ok;
    }

    public List<EmailJob> getJobs() {
        return jobs;
    }

    public CongestionController getController() {
        return controller;
    }

    public MailQueue getQueue() {
        return queue;
    }

    public int getSuccessCount() {
        return successCount.get();
    }

    public int getFailedCount() {
        return failedCount.get();
    }

    public int getRetryCount() {
        return retryCount.get();
    }

    public long getStartedAt() {
        return startedAt;
    }

    public long getElapsedMs() {
        if (startedAt == 0) {
            return 0;
        }
        return (endedAt > 0 ? endedAt : System.currentTimeMillis()) - startedAt;
    }

    public String getStopReason() {
        return stopReason;
    }

    public Settings getSettings() {
        return settings;
    }
}
