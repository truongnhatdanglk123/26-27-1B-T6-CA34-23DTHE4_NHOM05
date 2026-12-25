package massmailer.ui;

import massmailer.server.MockSmtpServer;
import massmailer.server.ServerConfig;

import javax.swing.*;
import javax.swing.border.TitledBorder;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.concurrent.ConcurrentLinkedQueue;

/** Giao diện điều khiển SMTP Server giả lập. */
public class ServerGUI extends JFrame {

    private final ServerConfig cfg = new ServerConfig();
    private MockSmtpServer server;

    private final JSpinner portSpin = new JSpinner(new SpinnerNumberModel(2525, 1, 65535, 1));
    private final JSpinner rateSpin = new JSpinner(new SpinnerNumberModel(30, 0, 100000, 5));
    private final JSpinner windowSpin = new JSpinner(new SpinnerNumberModel(10, 1, 3600, 1));
    private final JComboBox<ServerConfig.OverloadMode> modeBox = new JComboBox<>(ServerConfig.OverloadMode.values());
    private final JSpinner maxConnSpin = new JSpinner(new SpinnerNumberModel(10, 1, 1000, 1));
    private final JSpinner failSpin = new JSpinner(new SpinnerNumberModel(0.0, 0.0, 100.0, 1.0));
    private final JSpinner delaySpin = new JSpinner(new SpinnerNumberModel(0, 0, 60000, 100));
    private final JCheckBox authBox = new JCheckBox("Bắt buộc AUTH");
    private final JTextField userField = new JTextField("test", 8);
    private final JTextField passField = new JTextField("test", 8);
    private final JCheckBox saveBox = new JCheckBox("Lưu thư (.eml) vào thư mục mailbox/", true);
    private final JCheckBox verboseBox = new JCheckBox("Log chi tiết lệnh SMTP");

    private final JButton startBtn = new JButton("▶ Khởi động Server");
    private final JButton stopBtn = new JButton("■ Dừng Server");
    private final JLabel statusLabel = new JLabel("Server chưa chạy");
    private final JLabel statsLabel = new JLabel(" ");
    private final RateChartPanel chart = new RateChartPanel("Lưu lượng nhận tại Server",
            "Thư nhận (thư/phút)", "Giới hạn (thư/phút)", "Từ chối/giây");
    private final JTextArea logArea = new JTextArea();
    private final ConcurrentLinkedQueue<String> pendingLogs = new ConcurrentLinkedQueue<>();
    private final ArrayDeque<Integer> window = new ArrayDeque<>();

    public ServerGUI() {
        super("Mock SMTP Server - Giả lập máy chủ thư có giới hạn tốc độ");
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        setSize(1050, 760);
        setLocationRelativeTo(null);

        JPanel form = new JPanel(new GridBagLayout());
        form.setBorder(new TitledBorder("Cấu hình (thay đổi được khi đang chạy, trừ cổng)"));
        int r = 0;
        cell(form, r, 0, "Cổng lắng nghe:", portSpin);
        cell(form, r++, 1, "Kết nối đồng thời tối đa:", maxConnSpin);
        cell(form, r, 0, "Giới hạn (thư/phút/IP, 0=tắt):", rateSpin);
        cell(form, r++, 1, "Cửa sổ đo (giây):", windowSpin);
        cell(form, r, 0, "Khi vượt giới hạn:", modeBox);
        cell(form, r++, 1, "Lỗi ngẫu nhiên 451 (%):", failSpin);
        cell(form, r, 0, "Độ trễ xử lý DATA (ms):", delaySpin);
        JPanel authRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        authRow.add(authBox);
        authRow.add(new JLabel("User:"));
        authRow.add(userField);
        authRow.add(new JLabel("Pass:"));
        authRow.add(passField);
        cell(form, r++, 1, "Xác thực:", authRow);
        JPanel opts = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        opts.add(saveBox);
        opts.add(verboseBox);
        cell(form, r++, 0, "Tùy chọn:", opts);

        JButton openBox = new JButton("Mở thư mục mailbox");
        JButton clearLog = new JButton("Xóa log");
        openBox.addActionListener(e -> openFolder(new File(cfg.mailboxDir)));
        clearLog.addActionListener(e -> logArea.setText(""));
        startBtn.addActionListener(e -> startServer());
        stopBtn.addActionListener(e -> stopServer());
        startBtn.setFont(startBtn.getFont().deriveFont(Font.BOLD, 14f));

        JPanel buttons = new JPanel(new GridLayout(4, 1, 4, 4));
        buttons.add(startBtn);
        buttons.add(stopBtn);
        buttons.add(openBox);
        buttons.add(clearLog);

        statusLabel.setFont(statusLabel.getFont().deriveFont(Font.BOLD, 14f));
        JPanel status = new JPanel(new GridLayout(2, 1));
        status.add(statusLabel);
        status.add(statsLabel);
        status.setBorder(BorderFactory.createEmptyBorder(4, 8, 4, 8));

        JPanel north = new JPanel(new BorderLayout(6, 6));
        north.add(form, BorderLayout.CENTER);
        north.add(buttons, BorderLayout.EAST);
        north.add(status, BorderLayout.SOUTH);

        logArea.setEditable(false);
        logArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, chart, new JScrollPane(logArea));
        split.setResizeWeight(0.4);

        JPanel root = new JPanel(new BorderLayout(6, 6));
        root.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        root.add(north, BorderLayout.NORTH);
        root.add(split, BorderLayout.CENTER);
        add(root);

        // áp dụng cấu hình ngay khi thay đổi
        for (JSpinner s : new JSpinner[]{rateSpin, windowSpin, maxConnSpin, failSpin, delaySpin}) {
            s.addChangeListener(e -> applyConfig());
        }
        for (AbstractButton b : new AbstractButton[]{authBox, saveBox, verboseBox}) {
            b.addActionListener(e -> applyConfig());
        }
        modeBox.addActionListener(e -> applyConfig());

        updateButtons();
        new Timer(300, e -> flushLogs()).start();
        new Timer(1000, e -> sample()).start();

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                stopServer();
                dispose();
            }
        });
    }

    private void applyConfig() {
        cfg.ratePerMinute = (Integer) rateSpin.getValue();
        cfg.windowSeconds = (Integer) windowSpin.getValue();
        cfg.maxConnections = (Integer) maxConnSpin.getValue();
        cfg.randomFailPercent = ((Number) failSpin.getValue()).doubleValue();
        cfg.processingDelayMs = (Integer) delaySpin.getValue();
        cfg.overloadMode = (ServerConfig.OverloadMode) modeBox.getSelectedItem();
        cfg.requireAuth = authBox.isSelected();
        cfg.username = userField.getText();
        cfg.password = passField.getText();
        cfg.saveMessages = saveBox.isSelected();
        cfg.verbose = verboseBox.isSelected();
    }

    private void startServer() {
        applyConfig();
        cfg.port = (Integer) portSpin.getValue();
        server = new MockSmtpServer(cfg, pendingLogs::add);
        try {
            server.start();
            chart.clear();
            window.clear();
        } catch (IOException ex) {
            server = null;
            JOptionPane.showMessageDialog(this, "Không mở được cổng " + cfg.port + ": " + ex.getMessage(),
                    "Lỗi", JOptionPane.ERROR_MESSAGE);
        }
        updateButtons();
    }

    private void stopServer() {
        if (server != null) {
            server.stop();
        }
        updateButtons();
    }

    private void updateButtons() {
        boolean running = server != null && server.isRunning();
        startBtn.setEnabled(!running);
        stopBtn.setEnabled(running);
        portSpin.setEnabled(!running);
        statusLabel.setText(running ? "● Đang chạy tại cổng " + cfg.port : "○ Server đã dừng");
        statusLabel.setForeground(running ? new Color(46, 125, 50) : Color.GRAY);
    }

    private void flushLogs() {
        StringBuilder sb = new StringBuilder();
        String l;
        int n = 0;
        while (n++ < 2000 && (l = pendingLogs.poll()) != null) {
            sb.append(l).append('\n');
        }
        if (!sb.isEmpty()) {
            logArea.append(sb.toString());
            int len = logArea.getDocument().getLength();
            if (len > 400_000) {
                logArea.replaceRange("", 0, len - 300_000);
            }
            logArea.setCaretPosition(logArea.getDocument().getLength());
        }
    }

    private void sample() {
        MockSmtpServer s = server;
        if (s == null || !s.isRunning()) {
            return;
        }
        int acc = s.drainAcceptedSample();
        int rej = s.drainRejectedSample();
        window.addLast(acc);
        while (window.size() > 10) {
            window.removeFirst();
        }
        int sum = 0;
        for (int v : window) {
            sum += v;
        }
        chart.addSample(sum * 60.0 / window.size(), cfg.ratePerMinute, rej);
        statsLabel.setText(String.format("Kết nối đang mở: %d | Tổng kết nối: %d | Thư đã nhận: %d | Lượt từ chối (4xx): %d | Dữ liệu: %.1f KB",
                s.getActiveConnections(), s.getTotalConnections(), s.getAcceptedMessages(),
                s.getRejectedRequests(), s.getBytesReceived() / 1024.0));
    }

    private void openFolder(File dir) {
        try {
            dir.mkdirs();
            Desktop.getDesktop().open(dir);
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(this, "Thư mục: " + dir.getAbsolutePath());
        }
    }

    private static void cell(JPanel p, int row, int col, String label, JComponent comp) {
        GridBagConstraints l = new GridBagConstraints();
        l.gridx = col * 2;
        l.gridy = row;
        l.insets = new Insets(3, 6, 3, 4);
        l.anchor = GridBagConstraints.EAST;
        p.add(new JLabel(label), l);
        GridBagConstraints c = new GridBagConstraints();
        c.gridx = col * 2 + 1;
        c.gridy = row;
        c.insets = new Insets(3, 4, 3, 6);
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        p.add(comp, c);
    }
}
