package massmailer.smtp;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * SMTP Client tự cài đặt trên TCP Socket (RFC 5321), không dùng thư viện ngoài.
 * <p>
 * Hỗ trợ: EHLO/HELO, STARTTLS (RFC 3207), SSL/TLS ngầm định (cổng 465),
 * AUTH PLAIN / AUTH LOGIN (RFC 4954), MAIL FROM, RCPT TO, DATA (dot-stuffing),
 * RSET, QUIT. Một kết nối có thể gửi nhiều thư liên tiếp (tái sử dụng phiên).
 */
public class SmtpClient implements Closeable {

    private static final String CRLF = "\r\n";

    private final SmtpConfig config;
    private final Consumer<String> trace;
    private final Map<String, String> extensions = new HashMap<>();

    private Socket socket;
    private BufferedReader reader;
    private OutputStream writer;
    private volatile boolean connected;

    /**
     * @param trace nơi nhận log hội thoại "C: ..." / "S: ..." (có thể null)
     */
    public SmtpClient(SmtpConfig config, Consumer<String> trace) {
        this.config = config;
        this.trace = trace;
    }

    // ------------------------------------------------------------------ phiên

    /** Mở kết nối TCP, chào hỏi, nâng cấp TLS và xác thực nếu cần. */
    public void connect() throws SmtpException {
        try {
            Socket raw = (config.security == SmtpConfig.Security.SSL_TLS)
                    ? sslFactory().createSocket()
                    : new Socket();
            raw.connect(new InetSocketAddress(config.host, config.port), config.timeoutMs);
            socket = raw;
            socket.setSoTimeout(config.timeoutMs);
            socket.setTcpNoDelay(true);
            socket.setKeepAlive(true);
            if (socket instanceof SSLSocket ssl) {
                configureHostnameVerification(ssl);
                ssl.startHandshake();
                trace("*** Đã thiết lập SSL/TLS: " + ssl.getSession().getProtocol()
                        + " / " + ssl.getSession().getCipherSuite());
            }
            openStreams();
            connected = true;
        } catch (IOException e) {
            close();
            throw new SmtpException(-1, "Không thể kết nối tới " + config.host + ":" + config.port
                    + " - " + e.getMessage(), SmtpException.Stage.CONNECT, e);
        }

        try {
            expect(readReply(SmtpException.Stage.GREETING), SmtpException.Stage.GREETING, 220);
            ehlo();

            if (config.security == SmtpConfig.Security.STARTTLS) {
                if (!extensions.containsKey("STARTTLS")) {
                    throw new SmtpException(504, "Server không hỗ trợ STARTTLS",
                            SmtpException.Stage.STARTTLS);
                }
                expect(command("STARTTLS", SmtpException.Stage.STARTTLS), SmtpException.Stage.STARTTLS, 220);
                upgradeToTls();
                ehlo(); // RFC 3207: phải EHLO lại sau khi bắt tay TLS
            }

            if (config.hasAuth()) {
                authenticate();
            }
        } catch (SmtpException e) {
            close();
            throw e;
        }
    }

    /**
     * Gửi 1 thư trong phiên hiện tại.
     *
     * @param message nội dung MIME hoàn chỉnh (header + body, dòng kết thúc CRLF)
     * @return phản hồi cuối cùng của server sau DATA (thường là 250)
     */
    public SmtpReply sendMail(String from, String to, byte[] message) throws SmtpException {
        if (!isConnected()) {
            throw new SmtpException(-1, "Chưa kết nối", SmtpException.Stage.MAIL_FROM);
        }
        try {
            expect(command("MAIL FROM:<" + from + ">", SmtpException.Stage.MAIL_FROM),
                    SmtpException.Stage.MAIL_FROM, 250);
            expect(command("RCPT TO:<" + to + ">", SmtpException.Stage.RCPT_TO),
                    SmtpException.Stage.RCPT_TO, 250, 251);
            expect(command("DATA", SmtpException.Stage.DATA), SmtpException.Stage.DATA, 354);
            writeData(message);
            SmtpReply reply = readReply(SmtpException.Stage.DATA);
            expect(reply, SmtpException.Stage.DATA, 250);
            return reply;
        } catch (SmtpException e) {
            // Nếu server vẫn giữ kết nối thì RSET để dùng lại phiên cho thư tiếp theo
            if (isConnected() && e.getCode() > 0 && e.getCode() != 421) {
                resetQuietly();
            }
            throw e;
        }
    }

    /** Lệnh NOOP – kiểm tra phiên còn sống. */
    public boolean noop() {
        try {
            return command("NOOP", SmtpException.Stage.MAIL_FROM).code() == 250;
        } catch (SmtpException e) {
            return false;
        }
    }

    /** Kết thúc phiên lịch sự bằng QUIT rồi đóng socket. */
    public void quit() {
        if (isConnected()) {
            try {
                command("QUIT", SmtpException.Stage.QUIT);
            } catch (SmtpException ignored) {
                // không quan trọng
            }
        }
        close();
    }

    public boolean isConnected() {
        return connected && socket != null && !socket.isClosed();
    }

    public Map<String, String> getExtensions() {
        return extensions;
    }

    @Override
    public void close() {
        connected = false;
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
                // bỏ qua
            }
        }
    }

    // ------------------------------------------------------------ các bước con

    private void ehlo() throws SmtpException {
        String name = localHostName();
        SmtpReply reply = command("EHLO " + name, SmtpException.Stage.EHLO);
        extensions.clear();
        if (reply.code() == 250) {
            List<String> lines = reply.lines();
            for (int i = 1; i < lines.size(); i++) {
                String[] parts = lines.get(i).trim().split(" ", 2);
                extensions.put(parts[0].toUpperCase(), parts.length > 1 ? parts[1].toUpperCase() : "");
            }
        } else {
            // Server cũ không hỗ trợ ESMTP → quay về HELO
            expect(command("HELO " + name, SmtpException.Stage.EHLO), SmtpException.Stage.EHLO, 250);
        }
    }

    private void authenticate() throws SmtpException {
        String mechs = extensions.get("AUTH");
        if (mechs == null) {
            throw new SmtpException(504, "Server không công bố AUTH (có thể cần bật STARTTLS/SSL)",
                    SmtpException.Stage.AUTH);
        }
        Base64.Encoder b64 = Base64.getEncoder();
        if (mechs.contains("PLAIN")) {
            String token = b64.encodeToString(("\0" + config.username + "\0" + config.password)
                    .getBytes(StandardCharsets.UTF_8));
            SmtpReply r = command("AUTH PLAIN " + token, SmtpException.Stage.AUTH, "AUTH PLAIN ********");
            expect(r, SmtpException.Stage.AUTH, 235);
        } else if (mechs.contains("LOGIN")) {
            expect(command("AUTH LOGIN", SmtpException.Stage.AUTH), SmtpException.Stage.AUTH, 334);
            expect(command(b64.encodeToString(config.username.getBytes(StandardCharsets.UTF_8)),
                    SmtpException.Stage.AUTH, "<username base64>"), SmtpException.Stage.AUTH, 334);
            expect(command(b64.encodeToString(config.password.getBytes(StandardCharsets.UTF_8)),
                    SmtpException.Stage.AUTH, "<password base64>"), SmtpException.Stage.AUTH, 235);
        } else {
            throw new SmtpException(504, "Không có cơ chế AUTH được hỗ trợ: " + mechs,
                    SmtpException.Stage.AUTH);
        }
        trace("*** Xác thực thành công với tài khoản " + config.username);
    }

    private void upgradeToTls() throws SmtpException {
        try {
            SSLSocket ssl = (SSLSocket) sslFactory().createSocket(socket, config.host, config.port, true);
            ssl.setUseClientMode(true);
            configureHostnameVerification(ssl);
            ssl.startHandshake();
            socket = ssl;
            socket.setSoTimeout(config.timeoutMs);
            openStreams();
            trace("*** STARTTLS thành công: " + ssl.getSession().getProtocol()
                    + " / " + ssl.getSession().getCipherSuite());
        } catch (IOException e) {
            close();
            throw new SmtpException(-1, "Bắt tay TLS thất bại: " + e.getMessage(),
                    SmtpException.Stage.STARTTLS, e);
        }
    }

    private void resetQuietly() {
        try {
            command("RSET", SmtpException.Stage.MAIL_FROM);
        } catch (SmtpException ignored) {
            close();
        }
    }

    // ------------------------------------------------------------- I/O mức thấp

    private void openStreams() throws IOException {
        reader = new BufferedReader(new InputStreamReader(
                new BufferedInputStream(socket.getInputStream()), StandardCharsets.UTF_8));
        writer = new BufferedOutputStream(socket.getOutputStream(), 16 * 1024);
    }

    private SmtpReply command(String line, SmtpException.Stage stage) throws SmtpException {
        return command(line, stage, line);
    }

    private SmtpReply command(String line, SmtpException.Stage stage, String traceText) throws SmtpException {
        try {
            trace("C: " + traceText);
            writer.write((line + CRLF).getBytes(StandardCharsets.UTF_8));
            writer.flush();
        } catch (IOException e) {
            close();
            throw new SmtpException(-1, "Lỗi ghi dữ liệu lên socket: " + e.getMessage(), stage, e);
        }
        return readReply(stage);
    }

    /** Gửi nội dung thư sau lệnh DATA, áp dụng dot-stuffing (RFC 5321 §4.5.2). */
    private void writeData(byte[] data) throws SmtpException {
        try {
            boolean lineStart = true;
            for (byte b : data) {
                if (lineStart && b == '.') {
                    writer.write('.');
                }
                writer.write(b);
                lineStart = (b == '\n');
            }
            if (!lineStart) {
                writer.write(CRLF.getBytes(StandardCharsets.US_ASCII));
            }
            writer.write(("." + CRLF).getBytes(StandardCharsets.US_ASCII));
            writer.flush();
            trace("C: <" + data.length + " bytes nội dung MIME> + <CRLF>.<CRLF>");
        } catch (IOException e) {
            close();
            throw new SmtpException(-1, "Lỗi truyền nội dung thư: " + e.getMessage(),
                    SmtpException.Stage.DATA, e);
        }
    }

    /** Đọc một phản hồi SMTP (hỗ trợ nhiều dòng dạng "250-..." ... "250 ..."). */
    private SmtpReply readReply(SmtpException.Stage stage) throws SmtpException {
        List<String> lines = new ArrayList<>();
        int code;
        while (true) {
            String line;
            try {
                line = reader.readLine();
            } catch (SocketTimeoutException e) {
                close();
                throw new SmtpException(-1, "Hết thời gian chờ phản hồi từ server (timeout "
                        + config.timeoutMs + " ms)", stage, e);
            } catch (IOException e) {
                close();
                throw new SmtpException(-1, "Lỗi đọc socket: " + e.getMessage(), stage, e);
            }
            if (line == null) {
                close();
                throw new SmtpException(-1, "Server đã đóng kết nối TCP", stage);
            }
            trace("S: " + line);
            if (line.length() < 3) {
                throw new SmtpException(-1, "Phản hồi không hợp lệ: " + line, stage);
            }
            try {
                code = Integer.parseInt(line.substring(0, 3));
            } catch (NumberFormatException e) {
                throw new SmtpException(-1, "Phản hồi không hợp lệ: " + line, stage);
            }
            lines.add(line.length() > 4 ? line.substring(4) : "");
            if (line.length() == 3 || line.charAt(3) == ' ') {
                break;
            }
        }
        if (code == 421) {
            // 421: server sẽ đóng kết nối (RFC 5321 §3.8)
            close();
        }
        return new SmtpReply(code, lines);
    }

    private static void expect(SmtpReply reply, SmtpException.Stage stage, int... okCodes) throws SmtpException {
        for (int ok : okCodes) {
            if (reply.code() == ok) {
                return;
            }
        }
        throw new SmtpException(reply.code(), reply.message(), stage);
    }

    private void trace(String msg) {
        if (trace != null) {
            trace.accept(msg);
        }
    }

    // ------------------------------------------------------------------- TLS

    private SSLSocketFactory sslFactory() throws IOException {
        if (!config.trustAllCertificates) {
            return (SSLSocketFactory) SSLSocketFactory.getDefault();
        }
        try {
            TrustManager[] trustAll = {new X509TrustManager() {
                @Override
                public void checkClientTrusted(X509Certificate[] chain, String authType) {
                }

                @Override
                public void checkServerTrusted(X509Certificate[] chain, String authType) {
                }

                @Override
                public X509Certificate[] getAcceptedIssuers() {
                    return new X509Certificate[0];
                }
            }};
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, trustAll, new java.security.SecureRandom());
            return ctx.getSocketFactory();
        } catch (Exception e) {
            throw new IOException("Không khởi tạo được SSLContext: " + e.getMessage(), e);
        }
    }

    private void configureHostnameVerification(SSLSocket ssl) {
        if (!config.trustAllCertificates) {
            SSLParameters params = ssl.getSSLParameters();
            params.setEndpointIdentificationAlgorithm("HTTPS");
            ssl.setSSLParameters(params);
        }
    }

    private static String localHostName() {
        try {
            String name = InetAddress.getLocalHost().getHostName();
            if (name != null && name.matches("[A-Za-z0-9.-]+")) {
                return name;
            }
        } catch (IOException ignored) {
            // dùng mặc định
        }
        return "localhost";
    }
}
