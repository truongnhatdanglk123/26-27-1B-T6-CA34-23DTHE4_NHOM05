package massmailer.ui;

import massmailer.server.MockSmtpServer;
import massmailer.server.ServerConfig;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.concurrent.ConcurrentLinkedQueue;

/** Giao diện điều khiển Mock SMTP Server hiện đại. */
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
    private final JCheckBox saveBox = new JCheckBox("Lưu thư (.eml) vào mailbox/", true);
    private final JCheckBox verboseBox = new JCheckBox("Log chi tiết lệnh SMTP");

    private final Theme.ModernButton startBtn = Theme.successButton("Khởi động Server");
    private final Theme.ModernButton stopBtn = Theme.dangerButton("Dừng Server");
    private final Theme.StatusPill statusPill =
            new Theme.StatusPill("○ Đã dừng", Theme.TEXT_SECONDARY, Theme.NEUTRAL_SOFT);

    private final Theme.KpiCard kpiActive = new Theme.KpiCard("KẾT NỐI ĐANG MỞ", "0", Theme.PRIMARY);
    private final Theme.KpiCard kpiTotal = new Theme.KpiCard("TỔNG KẾT NỐI", "0", Theme.TEXT_PRIMARY);
    private final Theme.KpiCard kpiAccepted = new Theme.KpiCard("THƯ ĐÃ NHẬN", "0", Theme.SUCCESS);
    private final Theme.KpiCard kpiRejected = new Theme.KpiCard("TỪ CHỐI (4xx)", "0", Theme.DANGER);
    private final Theme.KpiCard kpiBytes = new Theme.KpiCard("DỮ LIỆU NHẬN", "0.0 KB", Theme.WARNING);

    private final RateChartPanel chart = new RateChartPanel("Lưu lượng nhận tại Server",
            "Thư nhận (thư/phút)", "Giới hạn (thư/phút)", "Từ chối/giây");
    private final JTextArea logArea = new JTextArea();
    private final ConcurrentLinkedQueue<String> pendingLogs = new ConcurrentLinkedQueue<>();
    private final ArrayDeque<Integer> window = new ArrayDeque<>();

    public ServerGUI() {
        super("Mock SMTP Server — Máy chủ SMTP giả lập có Rate Limit");
        Theme.applyGlobalDefaults();
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        setSize(1120, 820);
        setMinimumSize(new Dimension(920, 680));
        setLocationRelativeTo(null);

        for (JSpinner s : new JSpinner[]{portSpin, rateSpin, windowSpin, maxConnSpin, delaySpin}) {
            Theme.stylePlainIntSpinner(s);
        }
        Theme.styleSpinner(failSpin);
        Theme.styleCombo(modeBox);
        Theme.styleTextField(userField);
        Theme.styleTextField(passField);
        Theme.styleCheckBox(authBox);
        Theme.styleCheckBox(saveBox);
        Theme.styleCheckBox(verboseBox);

        startBtn.setIcon(Theme.icon(Theme.Glyph.PLAY, Color.WHITE));
        startBtn.setIconTextGap(8);
        stopBtn.setIcon(Theme.icon(Theme.Glyph.STOP, Color.WHITE));
        stopBtn.setIconTextGap(8);

        // ---- Thanh tiêu đề trên cùng (nền tối hiện đại)
        JPanel headerBar = new JPanel(new BorderLayout(12, 0));
        headerBar.setBackground(Theme.BG_SIDEBAR);
        headerBar.setBorder(new EmptyBorder(14, 20, 14, 20));

        JPanel titleBox = new JPanel(new FlowLayout(FlowLayout.LEFT, 12, 0));
        titleBox.setOpaque(false);
        JLabel title = new JLabel("Mock SMTP Server");
        title.setFont(new Font(Theme.FONT_FAMILY, Font.BOLD, 20));
        title.setForeground(Color.WHITE);
        titleBox.add(title);
        titleBox.add(statusPill);

        Theme.ModernButton openBox = Theme.secondaryButton("Mở thư mục mailbox");
        openBox.addActionListener(e -> openFolder(new File(cfg.mailboxDir)));
        startBtn.addActionListener(e -> startServer());
        stopBtn.addActionListener(e -> stopServer());

        JPanel headerActions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        headerActions.setOpaque(false);
        headerActions.add(startBtn);
        headerActions.add(stopBtn);
        headerActions.add(openBox);

        headerBar.add(titleBox, BorderLayout.WEST);
        headerBar.add(headerActions, BorderLayout.EAST);

        // ---- Hàng 5 thẻ KPI
        JPanel kpiRow = new JPanel(new GridLayout(1, 5, 10, 0));
        kpiRow.setOpaque(false);
        kpiRow.add(kpiActive);
        kpiRow.add(kpiTotal);
        kpiRow.add(kpiAccepted);
        kpiRow.add(kpiRejected);
        kpiRow.add(kpiBytes);

        // ---- Thẻ cấu hình
        JPanel form = new JPanel(new GridBagLayout());
        form.setOpaque(false);
        int r = 0;
        cell(form, r, 0, "Cổng lắng nghe:", portSpin);
        cell(form, r, 1, "Giới hạn (thư/phút/IP, 0=tắt):", rateSpin);
        cell(form, r++, 2, "Cửa sổ đo (giây):", windowSpin);

        cell(form, r, 0, "Kết nối đồng thời tối đa:", maxConnSpin);
        cell(form, r, 1, "Khi vượt giới hạn:", modeBox);
        cell(form, r++, 2, "Lỗi ngẫu nhiên 451 (%):", failSpin);

        cell(form, r, 0, "Độ trễ xử lý DATA (ms):", delaySpin);

        JPanel authRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        authRow.setOpaque(false);
        authRow.add(authBox);
        authRow.add(new JLabel("User:"));
        authRow.add(userField);
        authRow.add(new JLabel("Pass:"));
        authRow.add(passField);
        GridBagConstraints gAuth = new GridBagConstraints();
        gAuth.gridx = 2;
        gAuth.gridy = r;
        gAuth.gridwidth = 4;
        gAuth.insets = new Insets(4, 10, 4, 4);
        gAuth.anchor = GridBagConstraints.WEST;
        form.add(authRow, gAuth);
        r++;

        JPanel optsRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 12, 0));
        optsRow.setOpaque(false);
        optsRow.add(saveBox);
        optsRow.add(verboseBox);
        GridBagConstraints gOpt = new GridBagConstraints();
        gOpt.gridx = 0;
        gOpt.gridy = r;
        gOpt.gridwidth = 6;
        gOpt.insets = new Insets(4, 4, 2, 4);
        gOpt.anchor = GridBagConstraints.WEST;
        form.add(optsRow, gOpt);

        Theme.CardPanel configCard = Theme.titledCard("Cấu hình máy chủ & giả lập nghẽn mạng",
                "Có thể thay đổi trực tiếp khi Server đang chạy (trừ cổng lắng nghe)", form);

        // ---- Biểu đồ + Nhật ký console tối màu
        Theme.styleConsole(logArea);
        Theme.ModernButton clearLog = Theme.secondaryButton("Xóa log");
        clearLog.addActionListener(e -> logArea.setText(""));

        JPanel logHeader = new JPanel(new BorderLayout());
        logHeader.setOpaque(false);
        JLabel logTitle = new JLabel("Nhật ký kết nối & lưu lượng SMTP");
        logTitle.setFont(Theme.FONT_SECTION);
        logTitle.setForeground(Theme.TEXT_PRIMARY);
        logHeader.add(logTitle, BorderLayout.WEST);
        logHeader.add(clearLog, BorderLayout.EAST);

        Theme.CardPanel logCard = new Theme.CardPanel(12, new BorderLayout(0, 8));
        logCard.setBorder(new EmptyBorder(10, 14, 12, 14));
        logCard.add(logHeader, BorderLayout.NORTH);
        logCard.add(Theme.cleanScroll(logArea), BorderLayout.CENTER);

        chart.setMinimumSize(new Dimension(400, 185));
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, chart, logCard);
        split.setResizeWeight(0.45);
        split.setDividerLocation(200);
        split.setDividerSize(10);
        split.setOpaque(false);
        split.setBorder(null);

        JPanel topStack = new JPanel(new BorderLayout(0, 12));
        topStack.setOpaque(false);
        topStack.add(kpiRow, BorderLayout.NORTH);
        topStack.add(configCard, BorderLayout.CENTER);

        JPanel body = new JPanel(new BorderLayout(0, 12));
        body.setBackground(Theme.BG_CANVAS);
        body.setBorder(new EmptyBorder(14, 18, 16, 18));
        body.add(topStack, BorderLayout.NORTH);
        body.add(split, BorderLayout.CENTER);

        JPanel root = new JPanel(new BorderLayout());
        root.add(headerBar, BorderLayout.NORTH);
        root.add(body, BorderLayout.CENTER);
        setContentPane(root);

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
                    "Lỗi khởi động", JOptionPane.ERROR_MESSAGE);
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
        if (running) {
            statusPill.setStatus("● Đang chạy tại cổng " + cfg.port, Theme.SUCCESS_HOVER, Theme.SUCCESS_SOFT);
        } else {
            statusPill.setStatus("○ Server đã dừng", Theme.TEXT_SECONDARY, Theme.NEUTRAL_SOFT);
        }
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
        double rpm = sum * 60.0 / window.size();
        chart.addSample(rpm, cfg.ratePerMinute, rej);

        kpiActive.setValue(String.valueOf(s.getActiveConnections()));
        kpiActive.setSubtext("Tối đa: " + cfg.maxConnections + " kết nối");
        kpiTotal.setValue(String.valueOf(s.getTotalConnections()));
        kpiTotal.setSubtext("Phiên TCP đã nhận");
        kpiAccepted.setValue(String.valueOf(s.getAcceptedMessages()));
        kpiAccepted.setSubtext(String.format("Tốc độ: %.0f thư/phút", rpm));
        kpiRejected.setValue(String.valueOf(s.getRejectedRequests()));
        kpiRejected.setSubtext("Mã 421 / 450 / 451");
        kpiBytes.setValue(String.format("%.1f KB", s.getBytesReceived() / 1024.0));
        kpiBytes.setSubtext(cfg.saveMessages ? "Đang lưu .eml" : "Không lưu .eml");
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
        l.insets = new Insets(4, col == 0 ? 4 : 12, 4, 6);
        l.anchor = GridBagConstraints.EAST;
        JLabel lbl = new JLabel(label);
        lbl.setFont(Theme.FONT_SMALL_BOLD);
        lbl.setForeground(Theme.TEXT_SECONDARY);
        p.add(lbl, l);

        GridBagConstraints c = new GridBagConstraints();
        c.gridx = col * 2 + 1;
        c.gridy = row;
        c.insets = new Insets(4, 0, 4, 4);
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        p.add(comp, c);
    }
}
