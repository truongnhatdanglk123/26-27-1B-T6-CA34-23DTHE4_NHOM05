package massmailer.server;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * SMTP Server giả lập viết bằng ServerSocket (mô hình thread-per-connection).
 * <p>
 * Chức năng:
 * <ul>
 *   <li>Tiếp nhận kết nối TCP, xử lý tuần tự các lệnh EHLO/HELO, AUTH (PLAIN/LOGIN),
 *       MAIL FROM, RCPT TO, DATA, RSET, NOOP, VRFY, QUIT.</li>
 *   <li>Giới hạn tốc độ nhận theo cửa sổ trượt (sliding window) cho từng IP; vượt ngưỡng →
 *       trả 450 (giữ kết nối) hoặc 421 (đóng kết nối).</li>
 *   <li>Giới hạn số kết nối đồng thời (421), lỗi ngẫu nhiên 451, độ trễ nhân tạo.</li>
 *   <li>Địa chỉ chứa "bounce"/"invalid"/"unknown" → 550 (lỗi vĩnh viễn) để demo.</li>
 *   <li>Lưu thư nhận được thành file .eml và ghi log lưu lượng ra file.</li>
 * </ul>
 */
public class MockSmtpServer {

    private static final DateTimeFormatter LOG_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");

    private final ServerConfig cfg;
    private final Consumer<String> logSink;

    private ServerSocket serverSocket;
    private ExecutorService pool;
    private PrintWriter fileLog;
    private volatile boolean running;

    private final Map<String, Deque<Long>> rateHistory = new ConcurrentHashMap<>();
    private final AtomicInteger activeConnections = new AtomicInteger();
    private final AtomicLong totalConnections = new AtomicLong();
    private final AtomicLong acceptedMessages = new AtomicLong();
    private final AtomicLong rejectedRequests = new AtomicLong();
    private final AtomicLong bytesReceived = new AtomicLong();
    private final AtomicInteger acceptedSample = new AtomicInteger();
    private final AtomicInteger rejectedSample = new AtomicInteger();
    private final AtomicInteger sessionSeq = new AtomicInteger();

    public MockSmtpServer(ServerConfig cfg, Consumer<String> logSink) {
        this.cfg = cfg;
        this.logSink = logSink == null ? s -> { } : logSink;
    }

    // ---------------------------------------------------------- vòng đời

    public synchronized void start() throws IOException {
        if (running) {
            return;
        }
        serverSocket = new ServerSocket();
        serverSocket.setReuseAddress(true);
        serverSocket.bind(new InetSocketAddress(cfg.port), 100);
        openFileLog();
        running = true;
        pool = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r);
            t.setDaemon(true);
            return t;
        });
        Thread acceptor = new Thread(this::acceptLoop, "SMTP-Acceptor");
        acceptor.setDaemon(true);
        acceptor.start();
        log(String.format("SMTP Server giả lập đang lắng nghe cổng %d | giới hạn %d thư/phút/IP (cửa sổ %ds) | tối đa %d kết nối",
                cfg.port, cfg.ratePerMinute, cfg.windowSeconds, cfg.maxConnections));
    }

    public synchronized void stop() {
        if (!running) {
            return;
        }
        running = false;
        try {
            serverSocket.close();
        } catch (IOException ignored) {
            // bỏ qua
        }
        pool.shutdownNow();
        log("Server đã dừng. Tổng kết nối: " + totalConnections.get() + ", thư nhận: "
                + acceptedMessages.get() + ", lượt từ chối: " + rejectedRequests.get());
        if (fileLog != null) {
            fileLog.close();
            fileLog = null;
        }
    }

    public boolean isRunning() {
        return running;
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket s = serverSocket.accept();
                totalConnections.incrementAndGet();
                pool.submit(() -> new Session(s, sessionSeq.incrementAndGet()).run());
            } catch (SocketException e) {
                if (running) {
                    log("Lỗi accept: " + e.getMessage());
                }
            } catch (IOException e) {
                log("Lỗi accept: " + e.getMessage());
            }
        }
    }

    // ------------------------------------------------------ giới hạn tốc độ

    /** Kiểm tra & ghi nhận 1 yêu cầu gửi thư của IP. Trả về false nếu vượt ngưỡng. */
    private boolean tryConsumeRate(String ip) {
        int limit = cfg.ratePerMinute;
        if (limit <= 0) {
            return true;
        }
        int windowSec = Math.max(1, cfg.windowSeconds);
        long windowMs = windowSec * 1000L;
        int allowed = Math.max(1, (int) Math.round(limit * windowSec / 60.0));
        Deque<Long> d = rateHistory.computeIfAbsent(ip, k -> new ArrayDeque<>());
        synchronized (d) {
            long now = System.currentTimeMillis();
            while (!d.isEmpty() && now - d.peekFirst() >= windowMs) {
                d.pollFirst();
            }
            if (d.size() >= allowed) {
                return false;
            }
            d.addLast(now);
            return true;
        }
    }

    // ---------------------------------------------------------------- log

    private void openFileLog() {
        try {
            File f = new File(cfg.logFile);
            if (f.getParentFile() != null) {
                f.getParentFile().mkdirs();
            }
            fileLog = new PrintWriter(new OutputStreamWriter(new FileOutputStream(f, true), StandardCharsets.UTF_8), true);
        } catch (IOException e) {
            logSink.accept("Không mở được file log: " + e.getMessage());
        }
    }

    void log(String msg) {
        String line = "[" + LocalDateTime.now().format(LOG_TIME) + "] " + msg;
        logSink.accept(line);
        PrintWriter w = fileLog;
        if (w != null) {
            synchronized (w) {
                w.println(line);
            }
        }
    }

    // ------------------------------------------------------------ thống kê

    public int getActiveConnections() {
        return activeConnections.get();
    }

    public long getTotalConnections() {
        return totalConnections.get();
    }

    public long getAcceptedMessages() {
        return acceptedMessages.get();
    }

    public long getRejectedRequests() {
        return rejectedRequests.get();
    }

    public long getBytesReceived() {
        return bytesReceived.get();
    }

    public int drainAcceptedSample() {
        return acceptedSample.getAndSet(0);
    }

    public int drainRejectedSample() {
        return rejectedSample.getAndSet(0);
    }

    public ServerConfig getConfig() {
        return cfg;
    }

    // ============================================================ phiên SMTP

    /** Xử lý một kết nối client – máy trạng thái của giao thức SMTP. */
    private class Session {
        private final Socket socket;
        private final int id;
        private final String ip;
        private BufferedReader in;
        private BufferedWriter out;

        private boolean greeted;
        private boolean authenticated;
        private String mailFrom;
        private final List<String> rcptTo = new ArrayList<>();
        private int messagesInSession;

        Session(Socket socket, int id) {
            this.socket = socket;
            this.id = id;
            this.ip = socket.getInetAddress().getHostAddress();
        }

        void run() {
            int active = activeConnections.incrementAndGet();
            try (socket) {
                socket.setSoTimeout(5 * 60 * 1000);
                // ISO-8859-1 giữ nguyên từng byte khi đọc/ghi lại nội dung thư
                in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.ISO_8859_1));
                out = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.ISO_8859_1));
                log("#" + id + " Kết nối mới từ " + ip + ":" + socket.getPort() + " (đang mở: " + active + ")");

                if (active > cfg.maxConnections) {
                    rejected();
                    reply("421 4.7.0 " + cfg.hostname + " Too many concurrent connections, try again later");
                    log("#" + id + " Từ chối: vượt quá " + cfg.maxConnections + " kết nối đồng thời → 421");
                    return;
                }
                reply("220 " + cfg.hostname + " ESMTP MassMailer-MockServer ready");

                String line;
                while (running && (line = in.readLine()) != null) {
                    if (cfg.verbose) {
                        log("#" + id + " C: " + (line.toUpperCase().startsWith("AUTH") ? "AUTH ****" : line));
                    }
                    if (!handle(line)) {
                        break;
                    }
                }
            } catch (SocketTimeoutException e) {
                log("#" + id + " Hết thời gian chờ, đóng kết nối");
            } catch (IOException e) {
                if (running) {
                    log("#" + id + " Kết nối lỗi: " + e.getMessage());
                }
            } finally {
                activeConnections.decrementAndGet();
                log("#" + id + " Đóng kết nối " + ip + " (đã nhận " + messagesInSession + " thư trong phiên)");
            }
        }

        /** @return false nếu cần đóng kết nối */
        private boolean handle(String line) throws IOException {
            String cmd = line.length() >= 4 ? line.substring(0, 4).toUpperCase() : line.toUpperCase();
            String arg = line.length() > 5 ? line.substring(5).trim() : "";

            switch (cmd) {
                case "EHLO" -> {
                    greeted = true;
                    resetTransaction();
                    reply("250-" + cfg.hostname + " Hello " + (arg.isEmpty() ? ip : arg) + " [" + ip + "]",
                            "250-SIZE " + cfg.maxMessageBytes,
                            "250-8BITMIME",
                            "250-ENHANCEDSTATUSCODES",
                            "250-AUTH PLAIN LOGIN",
                            "250 HELP");
                }
                case "HELO" -> {
                    greeted = true;
                    resetTransaction();
                    reply("250 " + cfg.hostname + " Hello " + arg);
                }
                case "AUTH" -> handleAuth(arg);
                case "MAIL" -> {
                    return handleMail(arg);
                }
                case "RCPT" -> handleRcpt(arg);
                case "DATA" -> handleData();
                case "RSET" -> {
                    resetTransaction();
                    reply("250 2.0.0 OK");
                }
                case "NOOP" -> reply("250 2.0.0 OK");
                case "VRFY" -> reply("252 2.1.5 Cannot VRFY user, but will accept message");
                case "QUIT" -> {
                    reply("221 2.0.0 " + cfg.hostname + " Bye");
                    return false;
                }
                case "STAR" -> reply("454 4.7.0 TLS not available on mock server");
                default -> reply("500 5.5.2 Command unrecognized: " + line);
            }
            return true;
        }

        private void handleAuth(String arg) throws IOException {
            if (authenticated) {
                reply("503 5.5.1 Already authenticated");
                return;
            }
            String[] parts = arg.split(" ");
            String mech = parts[0].toUpperCase();
            String user, pass;
            try {
                Base64.Decoder dec = Base64.getDecoder();
                if (mech.equals("PLAIN")) {
                    String payload;
                    if (parts.length > 1) {
                        payload = parts[1];
                    } else {
                        reply("334 ");
                        payload = in.readLine();
                    }
                    String[] creds = new String(dec.decode(payload.trim()), StandardCharsets.UTF_8).split("\0", -1);
                    if (creds.length < 3) {
                        reply("501 5.5.2 Invalid PLAIN credentials");
                        return;
                    }
                    user = creds[1];
                    pass = creds[2];
                } else if (mech.equals("LOGIN")) {
                    reply("334 VXNlcm5hbWU6");
                    user = new String(dec.decode(in.readLine().trim()), StandardCharsets.UTF_8);
                    reply("334 UGFzc3dvcmQ6");
                    pass = new String(dec.decode(in.readLine().trim()), StandardCharsets.UTF_8);
                } else {
                    reply("504 5.5.4 Unrecognized authentication type");
                    return;
                }
            } catch (IllegalArgumentException | NullPointerException e) {
                reply("501 5.5.2 Cannot decode response");
                return;
            }
            if (!cfg.requireAuth || (user.equals(cfg.username) && pass.equals(cfg.password))) {
                authenticated = true;
                reply("235 2.7.0 Authentication successful");
                log("#" + id + " AUTH " + mech + " thành công: " + user);
            } else {
                reply("535 5.7.8 Authentication credentials invalid");
                log("#" + id + " AUTH thất bại cho user '" + user + "'");
            }
        }

        private boolean handleMail(String arg) throws IOException {
            if (!greeted) {
                reply("503 5.5.1 Send EHLO/HELO first");
                return true;
            }
            if (cfg.requireAuth && !authenticated) {
                reply("530 5.7.0 Authentication required");
                return true;
            }
            if (!arg.toUpperCase().startsWith("FROM:")) {
                reply("501 5.5.4 Syntax: MAIL FROM:<address>");
                return true;
            }
            // ---- Kiểm soát tốc độ nhận (Rate Limit) ----
            if (!tryConsumeRate(ip)) {
                rejected();
                if (cfg.overloadMode == ServerConfig.OverloadMode.CLOSE_421) {
                    reply("421 4.7.0 " + cfg.hostname + " Rate limit exceeded (" + cfg.ratePerMinute
                            + "/min), closing connection");
                    log("#" + id + " QUÁ TẢI: " + ip + " vượt " + cfg.ratePerMinute + " thư/phút → 421 + đóng kết nối");
                    return false;
                }
                reply("450 4.7.1 Rate limit exceeded (" + cfg.ratePerMinute + "/min), try again later");
                log("#" + id + " QUÁ TẢI: " + ip + " vượt " + cfg.ratePerMinute + " thư/phút → 450");
                return true;
            }
            resetTransaction();
            mailFrom = extractAddress(arg.substring(5));
            reply("250 2.1.0 Sender <" + mailFrom + "> OK");
            return true;
        }

        private void handleRcpt(String arg) throws IOException {
            if (mailFrom == null) {
                reply("503 5.5.1 Need MAIL command first");
                return;
            }
            if (!arg.toUpperCase().startsWith("TO:")) {
                reply("501 5.5.4 Syntax: RCPT TO:<address>");
                return;
            }
            String addr = extractAddress(arg.substring(3));
            String lower = addr.toLowerCase();
            if (!addr.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) {
                reply("553 5.1.3 Invalid recipient address syntax");
            } else if (lower.contains("bounce") || lower.contains("invalid") || lower.contains("unknown")) {
                reply("550 5.1.1 <" + addr + ">: Recipient address rejected: User unknown");
                log("#" + id + " Người nhận không tồn tại (giả lập): " + addr + " → 550");
            } else {
                rcptTo.add(addr);
                reply("250 2.1.5 Recipient <" + addr + "> OK");
            }
        }

        private void handleData() throws IOException {
            if (mailFrom == null || rcptTo.isEmpty()) {
                reply("503 5.5.1 Need RCPT command first");
                return;
            }
            reply("354 End data with <CR><LF>.<CR><LF>");
            StringBuilder data = new StringBuilder(8192);
            boolean tooBig = false;
            String line;
            while ((line = in.readLine()) != null) {
                if (line.equals(".")) {
                    break;
                }
                if (line.startsWith("..")) {
                    line = line.substring(1); // bỏ dot-stuffing
                }
                if (!tooBig) {
                    data.append(line).append("\r\n");
                    if (data.length() > cfg.maxMessageBytes) {
                        tooBig = true;
                    }
                }
            }
            if (line == null) {
                throw new IOException("Client ngắt kết nối giữa chừng khi truyền DATA");
            }
            if (tooBig) {
                resetTransaction();
                reply("552 5.3.4 Message size exceeds limit");
                return;
            }
            // Giả lập server xử lý chậm
            int delay = cfg.processingDelayMs;
            if (delay > 0) {
                try {
                    Thread.sleep(delay + ThreadLocalRandom.current().nextInt(Math.max(1, delay / 5)));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
            // Giả lập lỗi tạm thời ngẫu nhiên
            if (cfg.randomFailPercent > 0 && ThreadLocalRandom.current().nextDouble() * 100 < cfg.randomFailPercent) {
                rejected();
                resetTransaction();
                reply("451 4.3.0 Temporary server error (simulated), please retry later");
                log("#" + id + " Lỗi ngẫu nhiên giả lập → 451");
                return;
            }

            String queueId = Long.toHexString(System.nanoTime()).toUpperCase();
            bytesReceived.addAndGet(data.length());
            if (cfg.saveMessages) {
                saveMessage(queueId, data);
            }
            acceptedMessages.incrementAndGet();
            acceptedSample.incrementAndGet();
            messagesInSession++;
            log("#" + id + " Nhận thư " + queueId + ": " + mailFrom + " → " + String.join(", ", rcptTo)
                    + " (" + data.length() + " bytes)");
            resetTransaction();
            reply("250 2.0.0 OK: queued as " + queueId);
        }

        private void saveMessage(String queueId, StringBuilder data) {
            try {
                File dir = new File(cfg.mailboxDir, LocalDate.now().toString());
                dir.mkdirs();
                String header = "X-Mock-Received: from " + ip + " by " + cfg.hostname + "; "
                        + ZonedDateTime.now().format(DateTimeFormatter.RFC_1123_DATE_TIME) + "\r\n"
                        + "X-Mock-Envelope-From: <" + mailFrom + ">\r\n"
                        + "X-Mock-Envelope-To: <" + String.join(">, <", rcptTo) + ">\r\n";
                String safe = rcptTo.get(0).replaceAll("[^A-Za-z0-9@._-]", "_");
                File f = new File(dir, queueId + "_" + safe + ".eml");
                Files.write(f.toPath(), (header + data).getBytes(StandardCharsets.ISO_8859_1));
            } catch (IOException e) {
                log("#" + id + " Không lưu được thư: " + e.getMessage());
            }
        }

        private void resetTransaction() {
            mailFrom = null;
            rcptTo.clear();
        }

        private void rejected() {
            rejectedRequests.incrementAndGet();
            rejectedSample.incrementAndGet();
        }

        private void reply(String... lines) throws IOException {
            for (String l : lines) {
                out.write(l);
                out.write("\r\n");
                if (cfg.verbose) {
                    log("#" + id + " S: " + l);
                }
            }
            out.flush();
        }

        private String extractAddress(String s) {
            s = s.trim();
            int lt = s.indexOf('<'), gt = s.indexOf('>');
            if (lt >= 0 && gt > lt) {
                return s.substring(lt + 1, gt).trim();
            }
            int sp = s.indexOf(' ');
            return sp > 0 ? s.substring(0, sp) : s;
        }
    }
}
