package massmailer.ui;

import massmailer.core.CongestionController;
import massmailer.core.EngineListener;
import massmailer.core.MailEngine;
import massmailer.io.RecipientImporter;
import massmailer.io.ReportExporter;
import massmailer.model.Campaign;
import massmailer.model.EmailJob;
import massmailer.model.JobStatus;
import massmailer.model.Recipient;
import massmailer.smtp.SmtpClient;
import massmailer.smtp.SmtpConfig;
import massmailer.smtp.SmtpException;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.TableRowSorter;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Giao diện Client hiện đại: điều hướng 3 bước (Cấu hình SMTP → Chiến dịch → Gửi & Giám sát).
 */
public class ClientGUI extends JFrame implements EngineListener {

    private static final File SETTINGS_FILE = new File("massmailer-client.properties");
    private static final String[] PRESETS = {
            "Local Mock Server (localhost:2525)",
            "Gmail - STARTTLS (smtp.gmail.com:587)",
            "Gmail - SSL/TLS (smtp.gmail.com:465)",
            "Mailtrap Sandbox (sandbox.smtp.mailtrap.io:587)",
            "Tùy chỉnh"};

    // ---- điều hướng sidebar
    private final CardLayout pageLayout = new CardLayout();
    private final JPanel pageContainer = new JPanel(pageLayout);
    private final NavButton[] navButtons = new NavButton[3];
    private final JLabel sidebarServerLabel = new JLabel("localhost:2525");
    private final Theme.StatusPill sidebarStatePill =
            new Theme.StatusPill("Sẵn sàng", Theme.TEXT_SECONDARY, Theme.NEUTRAL_SOFT);

    // ---- cấu hình SMTP
    private final JComboBox<String> presetBox = new JComboBox<>(PRESETS);
    private final JTextField hostField = new JTextField("localhost", 24);
    private final JSpinner portSpin = new JSpinner(new SpinnerNumberModel(2525, 1, 65535, 1));
    private final JComboBox<SmtpConfig.Security> securityBox = new JComboBox<>(SmtpConfig.Security.values());
    private final JTextField userField = new JTextField(24);
    private final JPasswordField passField = new JPasswordField(24);
    private final JTextField fromField = new JTextField("sender@test.local", 24);
    private final JTextField fromNameField = new JTextField("CLB Lập Trình Mạng", 24);
    private final JSpinner timeoutSpin = new JSpinner(new SpinnerNumberModel(15, 1, 300, 1));
    private final JCheckBox trustAllBox = new JCheckBox("Bỏ qua kiểm tra chứng chỉ TLS (chỉ dùng khi thử nghiệm)");
    private final Theme.StatusPill connResultPill =
            new Theme.StatusPill("Chưa kiểm tra", Theme.TEXT_SECONDARY, Theme.NEUTRAL_SOFT);

    // ---- chiến dịch
    private final List<Recipient> recipients = new ArrayList<>();
    private final RecipientTableModel recipientModel = new RecipientTableModel();
    private final TableRowSorter<RecipientTableModel> recipientSorter = new TableRowSorter<>(recipientModel);
    private final JTextField recipientSearchField = new JTextField(16);
    private final Theme.StatusPill recipientCountPill =
            new Theme.StatusPill("0 người nhận", Theme.PRIMARY_HOVER, Theme.PRIMARY_SOFT);
    private final JTextField subjectField = new JTextField("Thư mời tham dự Hội thảo Lập trình Mạng - {{name}}");
    private final JTextArea bodyArea = new JTextArea();
    private final JCheckBox htmlBox = new JCheckBox("Nội dung HTML", true);
    private final DefaultListModel<File> attachModel = new DefaultListModel<>();
    private final JLabel attachSummary = new JLabel("Chưa có tệp đính kèm");

    // ---- gửi & giám sát
    private final JSpinner rpmSpin = new JSpinner(new SpinnerNumberModel(60, 1, 100000, 10));
    private final JSpinner minRpmSpin = new JSpinner(new SpinnerNumberModel(6, 1, 100000, 1));
    private final JSpinner threadSpin = new JSpinner(new SpinnerNumberModel(3, 1, 64, 1));
    private final JSpinner attemptsSpin = new JSpinner(new SpinnerNumberModel(5, 1, 50, 1));
    private final JSpinner latencySpin = new JSpinner(new SpinnerNumberModel(3000, 0, 120000, 500));
    private final JSpinner perConnSpin = new JSpinner(new SpinnerNumberModel(50, 1, 10000, 10));
    private final JSpinner retryBaseSpin = new JSpinner(new SpinnerNumberModel(5, 1, 3600, 1));
    private final JCheckBox traceBox = new JCheckBox("Log SMTP (C:/S:)");

    private final Theme.ModernButton startBtn = Theme.successButton("Bắt đầu gửi");
    private final Theme.ModernButton pauseBtn = Theme.warningButton("Tạm dừng");
    private final Theme.ModernButton stopBtn = Theme.dangerButton("Dừng");
    private final Theme.ModernButton exportBtn = Theme.secondaryButton("Xuất báo cáo CSV");

    private final Theme.StatusPill statePill =
            new Theme.StatusPill("Sẵn sàng", Theme.TEXT_SECONDARY, Theme.NEUTRAL_SOFT);
    private final JLabel elapsedLabel = new JLabel("00:00:00");

    private final Theme.KpiCard kpiSuccess = new Theme.KpiCard("THÀNH CÔNG", "0", Theme.SUCCESS);
    private final Theme.KpiCard kpiActive = new Theme.KpiCard("ĐANG GỬI / CHỜ", "0 / 0", Theme.PRIMARY);
    private final Theme.KpiCard kpiDeferred = new Theme.KpiCard("TẠM HOÃN (RETRY)", "0", Theme.WARNING);
    private final Theme.KpiCard kpiFailed = new Theme.KpiCard("THẤT BẠI", "0", Theme.DANGER);
    private final Theme.KpiCard kpiRpm = new Theme.KpiCard("RPM HIỆN TẠI", "-", Theme.PRIMARY_HOVER);
    private final Theme.KpiCard kpiLatency = new Theme.KpiCard("ĐỘ TRỄ EWMA", "0 ms", Theme.TEXT_PRIMARY);

    private final Theme.ModernProgressBar progress = new Theme.ModernProgressBar();
    private final RateChartPanel chart = new RateChartPanel("Tốc độ gửi theo thời gian thực",
            "Tốc độ thực tế (email/phút)", "Ngưỡng RPM hiện tại", "Lỗi/giây");
    private final JobTableModel jobModel = new JobTableModel();
    private final TableRowSorter<JobTableModel> jobSorter = new TableRowSorter<>(jobModel);
    private final JComboBox<String> jobFilterBox = new JComboBox<>(new String[]{
            "Tất cả trạng thái", "Chờ gửi", "Đang gửi", "Thành công", "Tạm hoãn", "Thất bại"});
    private final JTextField jobSearchField = new JTextField(18);
    private final JTextArea logArea = new JTextArea();

    private final ConcurrentLinkedQueue<String> pendingLogs = new ConcurrentLinkedQueue<>();
    private final ArrayDeque<Integer> sentWindow = new ArrayDeque<>();
    private volatile MailEngine engine;

    public ClientGUI() {
        super("Mass Mailer — Gửi Email Hàng Loạt (Queue & Congestion Control)");
        Theme.applyGlobalDefaults();
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        setSize(1340, 880);
        setMinimumSize(new Dimension(1080, 720));
        setLocationRelativeTo(null);

        JPanel root = new JPanel(new BorderLayout());
        root.setBackground(Theme.BG_CANVAS);

        pageContainer.setOpaque(false);
        pageContainer.add(buildConfigPage(), "0");
        pageContainer.add(buildCampaignPage(), "1");
        pageContainer.add(buildMonitorPage(), "2");

        root.add(buildSidebar(), BorderLayout.WEST);
        root.add(pageContainer, BorderLayout.CENTER);
        setContentPane(root);

        loadSettings();
        bodyArea.setText(defaultBody());
        updateSidebarServer();
        selectPage(0);
        updateButtons();

        new Timer(350, e -> refreshUi()).start();
        new Timer(1000, e -> sampleChart()).start();

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                if (engine != null && engine.isRunning()) {
                    int r = JOptionPane.showConfirmDialog(ClientGUI.this,
                            "Chiến dịch đang chạy. Bạn có muốn dừng và thoát không?",
                            "Xác nhận thoát", JOptionPane.YES_NO_OPTION);
                    if (r != JOptionPane.YES_OPTION) {
                        return;
                    }
                    engine.stop();
                }
                saveSettings();
                dispose();
            }
        });
    }

    // =============================================================== SIDEBAR

    private JPanel buildSidebar() {
        JPanel side = new JPanel(new BorderLayout());
        side.setBackground(Theme.BG_SIDEBAR);
        side.setPreferredSize(new Dimension(235, 0));
        side.setBorder(new EmptyBorder(20, 14, 18, 14));

        // Logo + tiêu đề
        JPanel brand = new JPanel(new BorderLayout(0, 4));
        brand.setOpaque(false);
        brand.setBorder(new EmptyBorder(0, 6, 22, 6));
        JLabel appTitle = new JLabel("Mass Mailer");
        appTitle.setFont(new Font(Theme.FONT_FAMILY, Font.BOLD, 22));
        appTitle.setForeground(Color.WHITE);
        JLabel appSub = new JLabel("Queue & Congestion Control");
        appSub.setFont(Theme.FONT_SMALL);
        appSub.setForeground(new Color(148, 163, 184));
        brand.add(appTitle, BorderLayout.NORTH);
        brand.add(appSub, BorderLayout.SOUTH);

        // 3 bước điều hướng
        JPanel navList = new JPanel();
        navList.setOpaque(false);
        navList.setLayout(new BoxLayout(navList, BoxLayout.Y_AXIS));

        JLabel menuLbl = new JLabel("QUY TRÌNH GỬI THƯ");
        menuLbl.setFont(new Font(Theme.FONT_FAMILY, Font.BOLD, 11));
        menuLbl.setForeground(new Color(100, 116, 139));
        menuLbl.setBorder(new EmptyBorder(0, 10, 10, 0));
        menuLbl.setAlignmentX(Component.LEFT_ALIGNMENT);
        navList.add(menuLbl);

        navButtons[0] = new NavButton("1", "Kết nối SMTP", "Máy chủ & xác thực");
        navButtons[1] = new NavButton("2", "Chiến dịch", "0 người nhận");
        navButtons[2] = new NavButton("3", "Gửi & Giám sát", "Biểu đồ & hàng đợi");

        for (int i = 0; i < navButtons.length; i++) {
            final int idx = i;
            navButtons[i].setAlignmentX(Component.LEFT_ALIGNMENT);
            navButtons[i].addActionListener(e -> selectPage(idx));
            navList.add(navButtons[i]);
            navList.add(Box.createVerticalStrut(6));
        }

        // Thẻ trạng thái ở chân sidebar
        Theme.CardPanel footer = new Theme.CardPanel(10, new BorderLayout(0, 8))
                .withColors(new Color(30, 41, 59), new Color(51, 65, 85));
        footer.setBorder(new EmptyBorder(12, 12, 12, 12));
        JLabel srvTitle = new JLabel("MÁY CHỦ HIỆN TẠI");
        srvTitle.setFont(new Font(Theme.FONT_FAMILY, Font.BOLD, 10));
        srvTitle.setForeground(new Color(148, 163, 184));
        sidebarServerLabel.setFont(Theme.FONT_SMALL_BOLD);
        sidebarServerLabel.setForeground(Color.WHITE);

        JPanel srvInfo = new JPanel(new BorderLayout(0, 3));
        srvInfo.setOpaque(false);
        srvInfo.add(srvTitle, BorderLayout.NORTH);
        srvInfo.add(sidebarServerLabel, BorderLayout.SOUTH);

        footer.add(srvInfo, BorderLayout.NORTH);
        footer.add(sidebarStatePill, BorderLayout.SOUTH);

        side.add(brand, BorderLayout.NORTH);
        side.add(navList, BorderLayout.CENTER);
        side.add(footer, BorderLayout.SOUTH);
        return side;
    }

    private void selectPage(int index) {
        pageLayout.show(pageContainer, String.valueOf(index));
        for (int i = 0; i < navButtons.length; i++) {
            navButtons[i].setActive(i == index);
        }
        updateSidebarServer();
    }

    private void updateSidebarServer() {
        String h = hostField.getText().trim();
        sidebarServerLabel.setText((h.isEmpty() ? "chưa cấu hình" : h) + ":" + portSpin.getValue());
    }

    private JPanel pageHeader(String title, String subtitle, JComponent rightAction) {
        JPanel hdr = new JPanel(new BorderLayout(12, 0));
        hdr.setOpaque(false);
        hdr.setBorder(new EmptyBorder(0, 0, 14, 0));

        JPanel left = new JPanel(new BorderLayout(0, 3));
        left.setOpaque(false);
        JLabel t = new JLabel(title);
        t.setFont(Theme.FONT_TITLE);
        t.setForeground(Theme.TEXT_PRIMARY);
        JLabel s = new JLabel(subtitle);
        s.setFont(Theme.FONT_LABEL);
        s.setForeground(Theme.TEXT_MUTED);
        left.add(t, BorderLayout.NORTH);
        left.add(s, BorderLayout.SOUTH);

        hdr.add(left, BorderLayout.CENTER);
        if (rightAction != null) {
            JPanel wrap = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
            wrap.setOpaque(false);
            wrap.add(rightAction);
            hdr.add(wrap, BorderLayout.EAST);
        }
        return hdr;
    }

    // =============================================================== BƯỚC 1

    private JComponent buildConfigPage() {
        Theme.styleCombo(presetBox);
        Theme.styleTextField(hostField);
        Theme.stylePlainIntSpinner(portSpin);
        Theme.styleCombo(securityBox);
        Theme.styleTextField(userField);
        Theme.styleTextField(passField);
        Theme.styleTextField(fromField);
        Theme.styleTextField(fromNameField);
        Theme.stylePlainIntSpinner(timeoutSpin);
        Theme.styleCheckBox(trustAllBox);

        // Quick preset chips
        JPanel quickPresets = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        quickPresets.setOpaque(false);
        String[] shortNames = {"Local Mock", "Gmail 587", "Gmail 465", "Mailtrap"};
        for (int i = 0; i < shortNames.length; i++) {
            final int idx = i;
            Theme.ModernButton chip = Theme.chipButton(shortNames[i]);
            chip.addActionListener(e -> {
                presetBox.setSelectedIndex(idx);
                applyPreset(idx);
            });
            quickPresets.add(chip);
        }

        // Hiện/ẩn mật khẩu
        char defaultEcho = passField.getEchoChar();
        JCheckBox showPass = new JCheckBox("Hiện");
        Theme.styleCheckBox(showPass);
        showPass.addActionListener(e -> passField.setEchoChar(showPass.isSelected() ? (char) 0 : defaultEcho));
        JPanel passWrap = new JPanel(new BorderLayout(6, 0));
        passWrap.setOpaque(false);
        passWrap.add(passField, BorderLayout.CENTER);
        passWrap.add(showPass, BorderLayout.EAST);

        JPanel form = new JPanel(new GridBagLayout());
        form.setOpaque(false);
        int r = 0;
        addFormRow(form, r++, "Chọn nhanh:", quickPresets);
        addFormRow(form, r++, "Cấu hình mẫu:", presetBox);
        addFormRow(form, r++, "SMTP Host:", hostField);
        addFormRow(form, r++, "Cổng (Port):", portSpin);
        addFormRow(form, r++, "Bảo mật đường truyền:", securityBox);
        addFormRow(form, r++, "Tên đăng nhập:", userField);
        addFormRow(form, r++, "Mật khẩu / App Password:", passWrap);
        addFormRow(form, r++, "Email người gửi (From):", fromField);
        addFormRow(form, r++, "Tên hiển thị:", fromNameField);
        addFormRow(form, r++, "Timeout (giây):", timeoutSpin);
        addFormRow(form, r++, "", trustAllBox);

        Theme.ModernButton testBtn = Theme.primaryButton("Kiểm tra kết nối");
        testBtn.addActionListener(e -> testConnection(testBtn));
        JPanel testBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 4));
        testBar.setOpaque(false);
        testBar.add(testBtn);
        testBar.add(connResultPill);
        addFormRow(form, r++, "", testBar);

        presetBox.addActionListener(e -> {
            applyPreset(presetBox.getSelectedIndex());
            updateSidebarServer();
        });
        hostField.getDocument().addDocumentListener(simpleDocListener(this::updateSidebarServer));
        portSpin.addChangeListener(e -> updateSidebarServer());

        Theme.CardPanel formCard = Theme.titledCard("Thông tin máy chủ SMTP",
                "Thiết lập địa chỉ máy chủ, cổng mã hóa TLS/STARTTLS và tài khoản gửi thư", form);

        // Thẻ hướng dẫn bên phải
        JPanel guideBody = new JPanel();
        guideBody.setOpaque(false);
        guideBody.setLayout(new BoxLayout(guideBody, BoxLayout.Y_AXIS));
        guideBody.add(guideBlock("Local Mock Server (Demo đồ án)",
                "Chạy run-server.bat trước. Dùng localhost:2525, không mã hóa, bỏ trống đăng nhập (hoặc test/test nếu bật AUTH).",
                Theme.PRIMARY_SOFT, Theme.PRIMARY_HOVER));
        guideBody.add(Box.createVerticalStrut(10));
        guideBody.add(guideBlock("Gmail thực tế (587 / 465)",
                "Bật xác minh 2 bước và tạo Mật khẩu ứng dụng tại myaccount.google.com/apppasswords. Tên đăng nhập và From phải trùng địa chỉ Gmail.",
                Theme.SUCCESS_SOFT, Theme.SUCCESS_HOVER));
        guideBody.add(Box.createVerticalStrut(10));
        guideBody.add(guideBlock("Mailtrap Sandbox",
                "Lấy Username / Password trong mục SMTP Settings của Inbox. Dùng host sandbox.smtp.mailtrap.io cổng 587 (STARTTLS).",
                Theme.WARNING_SOFT, Theme.WARNING_HOVER));
        guideBody.add(Box.createVerticalStrut(10));
        guideBody.add(guideBlock("Phân biệt STARTTLS vs SSL/TLS",
                "• STARTTLS (587): mở kết nối TCP thường rồi nâng cấp TLS bằng lệnh STARTTLS.\n"
                        + "• SSL/TLS (465): bắt tay mã hóa TLS ngay khi thiết lập socket.",
                Theme.NEUTRAL_SOFT, Theme.TEXT_PRIMARY));
        guideBody.add(Box.createVerticalGlue());

        Theme.CardPanel guideCard = Theme.titledCard("Hướng dẫn thiết lập nhanh",
                "Gợi ý cấu hình cho các máy chủ phổ biến", guideBody);
        guideCard.setPreferredSize(new Dimension(370, 0));

        JPanel content = new JPanel(new BorderLayout(16, 0));
        content.setOpaque(false);
        content.add(formCard, BorderLayout.CENTER);
        content.add(guideCard, BorderLayout.EAST);

        Theme.ModernButton nextBtn = Theme.primaryButton("Tiếp theo: Soạn chiến dịch");
        nextBtn.setIcon(Theme.icon(Theme.Glyph.ARROW_RIGHT, Color.WHITE));
        nextBtn.setHorizontalTextPosition(SwingConstants.LEADING);
        nextBtn.setIconTextGap(8);
        nextBtn.addActionListener(e -> selectPage(1));

        JPanel page = new JPanel(new BorderLayout());
        page.setOpaque(false);
        page.setBorder(new EmptyBorder(18, 22, 18, 22));
        page.add(pageHeader("Bước 1: Cấu hình kết nối SMTP",
                "Kết nối tới Local Mock Server để kiểm thử tắc nghẽn hoặc SMTP Server thực tế", nextBtn), BorderLayout.NORTH);
        page.add(content, BorderLayout.CENTER);
        return page;
    }

    private JPanel guideBlock(String title, String text, Color bg, Color titleColor) {
        Theme.CardPanel box = new Theme.CardPanel(10, new BorderLayout(0, 6)).withColors(bg, null);
        box.setBorder(new EmptyBorder(11, 13, 11, 13));
        box.setAlignmentX(Component.LEFT_ALIGNMENT);
        JLabel t = new JLabel(title);
        t.setFont(Theme.FONT_LABEL_BOLD);
        t.setForeground(titleColor);
        JLabel body = new JLabel("<html><body style='width:225px; line-height:1.35;'>"
                + text.replace("\n", "<br/>") + "</body></html>");
        body.setFont(Theme.FONT_SMALL);
        body.setForeground(Theme.TEXT_SECONDARY);
        box.add(t, BorderLayout.NORTH);
        box.add(body, BorderLayout.CENTER);
        box.setMaximumSize(new Dimension(Integer.MAX_VALUE, box.getPreferredSize().height + 28));
        return box;
    }

    private void applyPreset(int i) {
        switch (i) {
            case 0 -> setServer("localhost", 2525, SmtpConfig.Security.NONE);
            case 1 -> setServer("smtp.gmail.com", 587, SmtpConfig.Security.STARTTLS);
            case 2 -> setServer("smtp.gmail.com", 465, SmtpConfig.Security.SSL_TLS);
            case 3 -> setServer("sandbox.smtp.mailtrap.io", 587, SmtpConfig.Security.STARTTLS);
            default -> { }
        }
    }

    private void setServer(String host, int port, SmtpConfig.Security sec) {
        hostField.setText(host);
        portSpin.setValue(port);
        securityBox.setSelectedItem(sec);
    }

    private SmtpConfig buildSmtpConfig() {
        SmtpConfig c = new SmtpConfig();
        c.host = hostField.getText().trim();
        c.port = (Integer) portSpin.getValue();
        c.security = (SmtpConfig.Security) securityBox.getSelectedItem();
        c.username = userField.getText().trim();
        c.password = new String(passField.getPassword());
        c.fromEmail = fromField.getText().trim();
        if (c.fromEmail.isEmpty() && c.username.contains("@")) {
            c.fromEmail = c.username;
        }
        c.fromName = fromNameField.getText().trim();
        c.timeoutMs = (Integer) timeoutSpin.getValue() * 1000;
        c.trustAllCertificates = trustAllBox.isSelected();
        return c;
    }

    private void testConnection(JButton btn) {
        SmtpConfig cfg = buildSmtpConfig();
        btn.setEnabled(false);
        connResultPill.setStatus("Đang kết nối...", Theme.PRIMARY_HOVER, Theme.PRIMARY_SOFT);
        StringBuilder transcript = new StringBuilder();
        new SwingWorker<String, Void>() {
            long elapsed;

            @Override
            protected String doInBackground() {
                SmtpClient client = new SmtpClient(cfg, line -> transcript.append(line).append('\n'));
                long t0 = System.currentTimeMillis();
                try {
                    client.connect();
                    elapsed = System.currentTimeMillis() - t0;
                    String ext = String.join(", ", client.getExtensions().keySet());
                    client.quit();
                    return "✔ Kết nối thành công tới " + cfg + " trong " + elapsed
                            + " ms\nTiện ích server hỗ trợ: " + ext;
                } catch (SmtpException ex) {
                    client.close();
                    return "✖ Thất bại: " + ex;
                }
            }

            @Override
            protected void done() {
                btn.setEnabled(true);
                try {
                    String result = get();
                    boolean ok = result.startsWith("✔");
                    if (ok) {
                        connResultPill.setStatus("✔ Kết nối OK (" + elapsed + " ms)", Theme.SUCCESS_HOVER, Theme.SUCCESS_SOFT);
                    } else {
                        connResultPill.setStatus("✖ Kết nối thất bại", Theme.DANGER, Theme.DANGER_SOFT);
                    }
                    JTextArea ta = new JTextArea(result + "\n\n--- Hội thoại SMTP ---\n" + transcript, 18, 68);
                    Theme.styleConsole(ta);
                    JOptionPane.showMessageDialog(ClientGUI.this, Theme.cleanScroll(ta), "Kết quả kiểm tra kết nối",
                            ok ? JOptionPane.INFORMATION_MESSAGE : JOptionPane.ERROR_MESSAGE);
                } catch (Exception ex) {
                    connResultPill.setStatus("✖ Lỗi kiểm tra", Theme.DANGER, Theme.DANGER_SOFT);
                    JOptionPane.showMessageDialog(ClientGUI.this, ex.toString());
                }
            }
        }.execute();
    }

    // =============================================================== BƯỚC 2

    private JComponent buildCampaignPage() {
        // --- Cột trái: Danh sách người nhận
        JTable table = new JTable(recipientModel);
        table.setRowSorter(recipientSorter);
        Theme.styleTable(table);
        table.getColumnModel().getColumn(0).setMaxWidth(55);
        table.getColumnModel().getColumn(1).setPreferredWidth(185);

        Theme.ModernButton importBtn = Theme.primaryButton("Nhập CSV/Excel");
        Theme.ModernButton addBtn = Theme.secondaryButton("+ Thêm tay");
        Theme.ModernButton genBtn = Theme.secondaryButton("Tạo mẫu thử");
        Theme.ModernButton delBtn = Theme.secondaryButton("Xóa chọn");
        Theme.ModernButton clearBtn = Theme.dangerButton("Xóa hết");

        importBtn.addActionListener(e -> importRecipients());
        addBtn.addActionListener(e -> addManual());
        genBtn.addActionListener(e -> generateTestRecipients());
        delBtn.addActionListener(e -> {
            int[] rows = table.getSelectedRows();
            if (rows.length == 0) {
                return;
            }
            List<Recipient> remove = new ArrayList<>();
            for (int v : rows) {
                remove.add(recipients.get(table.convertRowIndexToModel(v)));
            }
            recipients.removeAll(remove);
            recipientsChanged();
        });
        clearBtn.addActionListener(e -> {
            if (!recipients.isEmpty() && JOptionPane.showConfirmDialog(this,
                    "Xóa toàn bộ " + recipients.size() + " người nhận?", "Xác nhận",
                    JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION) {
                recipients.clear();
                recipientsChanged();
            }
        });

        JPanel btnRow1 = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        btnRow1.setOpaque(false);
        btnRow1.add(importBtn);
        btnRow1.add(addBtn);
        btnRow1.add(genBtn);

        JPanel btnRow2 = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        btnRow2.setOpaque(false);
        btnRow2.add(delBtn);
        btnRow2.add(clearBtn);

        Theme.styleTextField(recipientSearchField);
        recipientSearchField.setToolTipText("Lọc theo email, tên hoặc trường bổ sung");
        recipientSearchField.getDocument().addDocumentListener(simpleDocListener(this::filterRecipients));

        JPanel searchRow = new JPanel(new BorderLayout(8, 0));
        searchRow.setOpaque(false);
        JLabel searchLbl = new JLabel("Tìm kiếm: ");
        searchLbl.setForeground(Theme.TEXT_SECONDARY);
        searchRow.add(searchLbl, BorderLayout.WEST);
        searchRow.add(recipientSearchField, BorderLayout.CENTER);
        searchRow.add(recipientCountPill, BorderLayout.EAST);

        JPanel leftTop = new JPanel();
        leftTop.setOpaque(false);
        leftTop.setLayout(new BoxLayout(leftTop, BoxLayout.Y_AXIS));
        btnRow1.setAlignmentX(Component.LEFT_ALIGNMENT);
        btnRow2.setAlignmentX(Component.LEFT_ALIGNMENT);
        searchRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        leftTop.add(btnRow1);
        leftTop.add(Box.createVerticalStrut(6));
        leftTop.add(btnRow2);
        leftTop.add(Box.createVerticalStrut(8));
        leftTop.add(searchRow);

        JPanel leftBody = new JPanel(new BorderLayout(0, 10));
        leftBody.setOpaque(false);
        leftBody.add(leftTop, BorderLayout.NORTH);
        leftBody.add(Theme.cleanScroll(table), BorderLayout.CENTER);

        Theme.CardPanel leftCard = Theme.titledCard("Danh sách người nhận",
                "Nhập từ CSV/Excel (.xlsx), nhập tay hoặc tạo dữ liệu thử", leftBody);

        // --- Cột phải: Nội dung thư
        Theme.styleTextField(subjectField);
        Theme.styleCheckBox(htmlBox);

        JPanel subjectRow = new JPanel(new BorderLayout(8, 0));
        subjectRow.setOpaque(false);
        JLabel subjLbl = new JLabel("Tiêu đề: ");
        subjLbl.setFont(Theme.FONT_LABEL_BOLD);
        subjectRow.add(subjLbl, BorderLayout.WEST);
        subjectRow.add(subjectField, BorderLayout.CENTER);

        Theme.ModernButton loadTplBtn = Theme.secondaryButton("Mở mẫu...");
        Theme.ModernButton previewBtn = Theme.primaryButton("Xem trước");
        loadTplBtn.addActionListener(e -> loadTemplate());
        previewBtn.addActionListener(e -> preview(table));

        JPanel modeRow = new JPanel(new BorderLayout(8, 0));
        modeRow.setOpaque(false);
        JPanel rightOpts = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        rightOpts.setOpaque(false);
        rightOpts.add(loadTplBtn);
        rightOpts.add(previewBtn);
        modeRow.add(htmlBox, BorderLayout.WEST);
        modeRow.add(rightOpts, BorderLayout.EAST);

        JPanel chips = new JPanel(new FlowLayout(FlowLayout.LEFT, 5, 0));
        chips.setOpaque(false);
        JLabel varLbl = new JLabel("Chèn biến cá nhân hóa: ");
        varLbl.setFont(Theme.FONT_SMALL_BOLD);
        varLbl.setForeground(Theme.TEXT_MUTED);
        chips.add(varLbl);
        for (String ph : new String[]{"{{name}}", "{{email}}", "{{lop}}", "{{ma_sv}}"}) {
            Theme.ModernButton c = Theme.chipButton("+ " + ph);
            c.addActionListener(e -> insertAtCaret(ph));
            chips.add(c);
        }

        JPanel editorTop = new JPanel();
        editorTop.setOpaque(false);
        editorTop.setLayout(new BoxLayout(editorTop, BoxLayout.Y_AXIS));
        subjectRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        modeRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        chips.setAlignmentX(Component.LEFT_ALIGNMENT);
        editorTop.add(subjectRow);
        editorTop.add(Box.createVerticalStrut(8));
        editorTop.add(modeRow);
        editorTop.add(Box.createVerticalStrut(6));
        editorTop.add(chips);

        bodyArea.setFont(Theme.FONT_MONO);
        bodyArea.setLineWrap(true);
        bodyArea.setWrapStyleWord(true);
        bodyArea.setBorder(new EmptyBorder(10, 12, 10, 12));
        bodyArea.setForeground(Theme.TEXT_PRIMARY);
        bodyArea.setBackground(Color.WHITE);

        // Thanh đính kèm gọn gàng
        JList<File> attachList = new JList<>(attachModel);
        attachList.setVisibleRowCount(2);
        attachList.setFont(Theme.FONT_SMALL);
        attachList.setBackground(Theme.BG_SUBTLE);
        attachList.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object val, int idx, boolean sel, boolean focus) {
                super.getListCellRendererComponent(list, val, idx, sel, focus);
                if (val instanceof File f) {
                    setText("📎 " + f.getName() + " (" + Math.max(1, f.length() / 1024) + " KB)");
                }
                setBorder(new EmptyBorder(2, 6, 2, 6));
                return this;
            }
        });
        Theme.ModernButton addAtt = Theme.secondaryButton("Đính kèm tệp...");
        Theme.ModernButton delAtt = Theme.secondaryButton("Bỏ tệp");
        addAtt.addActionListener(e -> {
            JFileChooser fc = new JFileChooser();
            fc.setMultiSelectionEnabled(true);
            if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                for (File f : fc.getSelectedFiles()) {
                    attachModel.addElement(f);
                }
                updateAttachSummary();
            }
        });
        delAtt.addActionListener(e -> {
            for (File f : attachList.getSelectedValuesList()) {
                attachModel.removeElement(f);
            }
            updateAttachSummary();
        });

        JPanel attHeader = new JPanel(new BorderLayout());
        attHeader.setOpaque(false);
        attachSummary.setFont(Theme.FONT_SMALL_BOLD);
        attachSummary.setForeground(Theme.TEXT_SECONDARY);
        JPanel attBtns = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        attBtns.setOpaque(false);
        attBtns.add(addAtt);
        attBtns.add(delAtt);
        attHeader.add(attachSummary, BorderLayout.WEST);
        attHeader.add(attBtns, BorderLayout.EAST);

        JPanel attachBox = new JPanel(new BorderLayout(0, 6));
        attachBox.setOpaque(false);
        attachBox.add(attHeader, BorderLayout.NORTH);
        attachBox.add(Theme.cleanScroll(attachList), BorderLayout.CENTER);

        JPanel rightBody = new JPanel(new BorderLayout(0, 10));
        rightBody.setOpaque(false);
        rightBody.add(editorTop, BorderLayout.NORTH);
        rightBody.add(Theme.cleanScroll(bodyArea), BorderLayout.CENTER);
        rightBody.add(attachBox, BorderLayout.SOUTH);

        Theme.CardPanel rightCard = Theme.titledCard("Soạn nội dung thư",
                "Hỗ trợ tiếng Việt UTF-8, HTML, cá nhân hóa theo cột và tệp đính kèm", rightBody);

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, leftCard, rightCard);
        split.setResizeWeight(0.45);
        split.setDividerSize(10);
        split.setOpaque(false);
        split.setBorder(null);

        Theme.ModernButton nextBtn = Theme.successButton("Tiếp theo: Gửi & Giám sát");
        nextBtn.setIcon(Theme.icon(Theme.Glyph.ARROW_RIGHT, Color.WHITE));
        nextBtn.setHorizontalTextPosition(SwingConstants.LEADING);
        nextBtn.setIconTextGap(8);
        nextBtn.addActionListener(e -> selectPage(2));

        JPanel page = new JPanel(new BorderLayout());
        page.setOpaque(false);
        page.setBorder(new EmptyBorder(18, 22, 18, 22));
        page.add(pageHeader("Bước 2: Chiến dịch & Danh sách người nhận",
                "Chuẩn bị danh sách email nhận, cá nhân hóa nội dung và kiểm tra xem trước", nextBtn), BorderLayout.NORTH);
        page.add(split, BorderLayout.CENTER);
        return page;
    }

    private void insertAtCaret(String text) {
        int pos = bodyArea.getCaretPosition();
        bodyArea.insert(text, pos);
        bodyArea.requestFocusInWindow();
    }

    private void updateAttachSummary() {
        int n = attachModel.size();
        attachSummary.setText(n == 0 ? "Chưa có tệp đính kèm" : "Tệp đính kèm (" + n + " tệp)");
    }

    private void filterRecipients() {
        String q = recipientSearchField.getText().trim().toLowerCase();
        if (q.isEmpty()) {
            recipientSorter.setRowFilter(null);
            return;
        }
        recipientSorter.setRowFilter(new RowFilter<>() {
            @Override
            public boolean include(Entry<? extends RecipientTableModel, ? extends Integer> e) {
                for (int i = 1; i < e.getValueCount(); i++) {
                    Object v = e.getValue(i);
                    if (v != null && v.toString().toLowerCase().contains(q)) {
                        return true;
                    }
                }
                return false;
            }
        });
    }

    private void importRecipients() {
        JFileChooser fc = new JFileChooser(new File("."));
        fc.setFileFilter(new FileNameExtensionFilter("CSV / Excel (*.csv, *.txt, *.xlsx)", "csv", "txt", "xlsx"));
        if (fc.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        try {
            RecipientImporter.Result res = RecipientImporter.importFile(fc.getSelectedFile());
            Set<String> existing = existingEmails();
            int added = 0, dup = res.duplicates();
            for (Recipient r : res.recipients()) {
                if (existing.add(r.getEmail().toLowerCase())) {
                    recipients.add(r);
                    added++;
                } else {
                    dup++;
                }
            }
            recipientsChanged();
            JOptionPane.showMessageDialog(this, String.format(
                    "Đã nhập %d người nhận.\nBỏ qua %d dòng email không hợp lệ, %d dòng trùng lặp.",
                    added, res.invalid(), dup), "Nhập danh sách", JOptionPane.INFORMATION_MESSAGE);
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this, "Lỗi đọc file: " + ex.getMessage(), "Lỗi", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void addManual() {
        JTextArea ta = new JTextArea(10, 46);
        ta.setFont(Theme.FONT_MONO);
        ta.setText("nguyenvana@example.com, Nguyễn Văn A\n");
        int r = JOptionPane.showConfirmDialog(this, new Object[]{
                "Mỗi dòng một người nhận theo dạng: email, tên", Theme.cleanScroll(ta)},
                "Thêm người nhận thủ công", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (r == JOptionPane.OK_OPTION) {
            RecipientImporter.Result res = RecipientImporter.parseText(ta.getText(), existingEmails());
            recipients.addAll(res.recipients());
            recipientsChanged();
            if (res.invalid() + res.duplicates() > 0) {
                JOptionPane.showMessageDialog(this, "Bỏ qua " + res.invalid() + " dòng không hợp lệ, "
                        + res.duplicates() + " dòng trùng.");
            }
        }
    }

    private void generateTestRecipients() {
        JSpinner count = new JSpinner(new SpinnerNumberModel(100, 1, 100000, 25));
        Theme.styleSpinner(count);
        JCheckBox bounce = new JCheckBox("Chèn ~2% địa chỉ lỗi (bounce) để minh họa lỗi vĩnh viễn 550", true);
        int r = JOptionPane.showConfirmDialog(this, new Object[]{"Số lượng người nhận thử nghiệm:", count, bounce},
                "Tạo dữ liệu thử (dùng với Local Mock Server)", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        if (r != JOptionPane.OK_OPTION) {
            return;
        }
        int n = (Integer) count.getValue();
        Set<String> existing = existingEmails();
        String[] ho = {"Nguyễn", "Trần", "Lê", "Phạm", "Hoàng", "Huỳnh", "Phan", "Vũ", "Võ", "Đặng"};
        String[] ten = {"An", "Bình", "Châu", "Dũng", "Giang", "Hà", "Khoa", "Linh", "Minh", "Ngọc", "Phúc", "Quân", "Thảo", "Uyên", "Vy"};
        int base = recipients.size();
        for (int i = 1; i <= n; i++) {
            int k = base + i;
            boolean isBounce = bounce.isSelected() && i % 50 == 0;
            String email = (isBounce ? "bounce" : "user") + String.format("%05d", k) + "@test.local";
            if (!existing.add(email)) {
                continue;
            }
            String name = ho[k % ho.length] + " " + ten[(k * 7) % ten.length];
            recipients.add(new Recipient(email, name, Map.of("ma_sv", "SV" + (20000 + k), "lop", "23DTHE4")));
        }
        recipientsChanged();
    }

    private Set<String> existingEmails() {
        Set<String> s = new HashSet<>();
        for (Recipient r : recipients) {
            s.add(r.getEmail().toLowerCase());
        }
        return s;
    }

    private void recipientsChanged() {
        recipientModel.fireTableDataChanged();
        String txt = recipients.size() + " người nhận";
        recipientCountPill.setStatus(txt, Theme.PRIMARY_HOVER, Theme.PRIMARY_SOFT);
        navButtons[1].setSubtitle(txt);
    }

    private void loadTemplate() {
        JFileChooser fc = new JFileChooser(new File("."));
        fc.setFileFilter(new FileNameExtensionFilter("HTML / Text", "html", "htm", "txt"));
        if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            try {
                File f = fc.getSelectedFile();
                bodyArea.setText(Files.readString(f.toPath(), StandardCharsets.UTF_8));
                bodyArea.setCaretPosition(0);
                htmlBox.setSelected(f.getName().toLowerCase().contains(".htm"));
            } catch (IOException ex) {
                JOptionPane.showMessageDialog(this, "Lỗi đọc file: " + ex.getMessage());
            }
        }
    }

    private void preview(JTable table) {
        Recipient r;
        int sel = table.getSelectedRow();
        if (sel >= 0) {
            r = recipients.get(table.convertRowIndexToModel(sel));
        } else if (!recipients.isEmpty()) {
            r = recipients.get(0);
        } else {
            r = new Recipient("nguyenvana@example.com", "Nguyễn Văn A", Map.of("lop", "23DTHE4"));
        }
        String subject = r.personalize(subjectField.getText(), false);
        String body = r.personalize(bodyArea.getText(), htmlBox.isSelected());
        JEditorPane pane = new JEditorPane(htmlBox.isSelected() ? "text/html" : "text/plain", body);
        pane.setEditable(false);
        pane.setCaretPosition(0);
        JScrollPane sp = Theme.cleanScroll(pane);
        sp.setPreferredSize(new Dimension(700, 480));
        JOptionPane.showMessageDialog(this, new Object[]{"Gửi tới: " + r, "Tiêu đề: " + subject, sp},
                "Xem trước thư", JOptionPane.PLAIN_MESSAGE);
    }

    // =============================================================== BƯỚC 3

    private JComponent buildMonitorPage() {
        for (JSpinner s : new JSpinner[]{rpmSpin, minRpmSpin, threadSpin, attemptsSpin, latencySpin, perConnSpin, retryBaseSpin}) {
            Theme.stylePlainIntSpinner(s);
        }
        Theme.styleCheckBox(traceBox);
        traceBox.setToolTipText("Ghi chi tiết hội thoại lệnh SMTP (C:/S:)");
        Theme.styleCombo(jobFilterBox);
        Theme.styleTextField(jobSearchField);

        startBtn.setIcon(Theme.icon(Theme.Glyph.PLAY, Color.WHITE));
        startBtn.setIconTextGap(8);
        pauseBtn.setIcon(Theme.icon(Theme.Glyph.PAUSE, Color.WHITE));
        pauseBtn.setIconTextGap(8);
        stopBtn.setIcon(Theme.icon(Theme.Glyph.STOP, Color.WHITE));
        stopBtn.setIconTextGap(8);

        rpmSpin.addChangeListener(e -> {
            MailEngine en = engine;
            if (en != null && en.isRunning()) {
                en.getController().setMaxRpm(((Number) rpmSpin.getValue()).doubleValue());
                onLog("Người dùng thay đổi RPM tối đa → " + rpmSpin.getValue());
            }
        });
        minRpmSpin.addChangeListener(e -> {
            MailEngine en = engine;
            if (en != null && en.isRunning()) {
                en.getController().setMinRpm(((Number) minRpmSpin.getValue()).doubleValue());
            }
        });

        startBtn.addActionListener(e -> startCampaign());
        pauseBtn.addActionListener(e -> togglePause());
        stopBtn.addActionListener(e -> {
            if (engine != null) {
                engine.stop();
            }
        });
        exportBtn.addActionListener(e -> exportReport());

        // Thanh hành động trên cùng
        JPanel actionBtns = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 0));
        actionBtns.setOpaque(false);
        actionBtns.add(startBtn);
        actionBtns.add(pauseBtn);
        actionBtns.add(stopBtn);
        actionBtns.add(exportBtn);

        elapsedLabel.setFont(new Font(Theme.MONO_FAMILY, Font.BOLD, 14));
        elapsedLabel.setForeground(Theme.TEXT_SECONDARY);
        JPanel statusRight = new JPanel(new FlowLayout(FlowLayout.RIGHT, 10, 0));
        statusRight.setOpaque(false);
        statusRight.add(statePill);
        statusRight.add(elapsedLabel);

        // Thẻ cấu hình điều tiết gọn (2 hàng x 4 cặp)
        JPanel paramsGrid = new JPanel(new GridBagLayout());
        paramsGrid.setOpaque(false);
        addParamCell(paramsGrid, 0, 0, "RPM tối đa:", rpmSpin);
        addParamCell(paramsGrid, 1, 0, "RPM tối thiểu:", minRpmSpin);
        addParamCell(paramsGrid, 2, 0, "Số luồng:", threadSpin);
        addParamCell(paramsGrid, 3, 0, "Thử tối đa:", attemptsSpin);
        addParamCell(paramsGrid, 0, 1, "Ngưỡng trễ (ms):", latencySpin);
        addParamCell(paramsGrid, 1, 1, "Thư / kết nối:", perConnSpin);
        addParamCell(paramsGrid, 2, 1, "Retry cơ sở (s):", retryBaseSpin);
        GridBagConstraints gTrace = new GridBagConstraints();
        gTrace.gridx = 6;
        gTrace.gridy = 1;
        gTrace.gridwidth = 2;
        gTrace.insets = new Insets(3, 10, 3, 4);
        gTrace.anchor = GridBagConstraints.WEST;
        paramsGrid.add(traceBox, gTrace);

        Theme.CardPanel controlCard = new Theme.CardPanel(12, new BorderLayout(0, 10));
        controlCard.setBorder(new EmptyBorder(12, 14, 12, 14));
        JPanel barTop = new JPanel(new BorderLayout());
        barTop.setOpaque(false);
        barTop.add(actionBtns, BorderLayout.WEST);
        barTop.add(statusRight, BorderLayout.EAST);
        controlCard.add(barTop, BorderLayout.NORTH);
        controlCard.add(paramsGrid, BorderLayout.CENTER);

        // 6 thẻ KPI nổi bật
        JPanel kpiRow = new JPanel(new GridLayout(1, 6, 10, 0));
        kpiRow.setOpaque(false);
        kpiRow.add(kpiSuccess);
        kpiRow.add(kpiActive);
        kpiRow.add(kpiDeferred);
        kpiRow.add(kpiFailed);
        kpiRow.add(kpiRpm);
        kpiRow.add(kpiLatency);

        progress.setString("Chưa bắt đầu chiến dịch");

        JPanel topSection = new JPanel(new BorderLayout(0, 10));
        topSection.setOpaque(false);
        topSection.add(controlCard, BorderLayout.NORTH);
        topSection.add(kpiRow, BorderLayout.CENTER);
        topSection.add(progress, BorderLayout.SOUTH);

        // Bảng hàng đợi + bộ lọc trạng thái
        JTable jobTable = new JTable(jobModel);
        jobTable.setRowSorter(jobSorter);
        Theme.styleTable(jobTable);
        jobTable.setDefaultRenderer(JobStatus.class, new JobTableModel.StatusRenderer());
        jobTable.getColumnModel().getColumn(0).setMaxWidth(55);
        jobTable.getColumnModel().getColumn(1).setPreferredWidth(190);
        jobTable.getColumnModel().getColumn(3).setPreferredWidth(115);
        jobTable.getColumnModel().getColumn(6).setPreferredWidth(300);

        jobFilterBox.addActionListener(e -> applyJobFilter());
        jobSearchField.getDocument().addDocumentListener(simpleDocListener(this::applyJobFilter));

        JPanel queueToolbar = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));
        queueToolbar.setOpaque(false);
        JLabel fLbl = new JLabel("Lọc trạng thái: ");
        fLbl.setForeground(Theme.TEXT_SECONDARY);
        JLabel sLbl = new JLabel("Tìm email / lỗi: ");
        sLbl.setForeground(Theme.TEXT_SECONDARY);
        queueToolbar.add(fLbl);
        queueToolbar.add(jobFilterBox);
        queueToolbar.add(Box.createHorizontalStrut(6));
        queueToolbar.add(sLbl);
        queueToolbar.add(jobSearchField);

        JPanel queuePanel = new JPanel(new BorderLayout(0, 6));
        queuePanel.setBackground(Theme.BG_CARD);
        queuePanel.setBorder(new EmptyBorder(6, 8, 8, 8));
        queuePanel.add(queueToolbar, BorderLayout.NORTH);
        queuePanel.add(Theme.cleanScroll(jobTable), BorderLayout.CENTER);

        // Nhật ký nền tối kiểu console
        Theme.styleConsole(logArea);
        Theme.ModernButton clearLogBtn = Theme.secondaryButton("Xóa log");
        clearLogBtn.addActionListener(e -> logArea.setText(""));
        JPanel logBar = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 4));
        logBar.setBackground(Theme.BG_CARD);
        logBar.add(clearLogBtn);
        JPanel logPanel = new JPanel(new BorderLayout());
        logPanel.setBackground(Theme.BG_CARD);
        logPanel.add(logBar, BorderLayout.NORTH);
        logPanel.add(Theme.cleanScroll(logArea), BorderLayout.CENTER);

        JTabbedPane lowerTabs = new JTabbedPane();
        lowerTabs.addTab("Hàng đợi (Message Queue)", queuePanel);
        lowerTabs.addTab("Nhật ký hệ thống", logPanel);

        Theme.CardPanel lowerCard = new Theme.CardPanel(12, new BorderLayout());
        lowerCard.setBorder(new EmptyBorder(6, 8, 8, 8));
        lowerCard.add(lowerTabs, BorderLayout.CENTER);

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, chart, lowerCard);
        split.setResizeWeight(0.42);
        split.setDividerSize(10);
        split.setOpaque(false);
        split.setBorder(null);

        JPanel page = new JPanel(new BorderLayout(0, 12));
        page.setOpaque(false);
        page.setBorder(new EmptyBorder(16, 22, 16, 22));
        page.add(topSection, BorderLayout.NORTH);
        page.add(split, BorderLayout.CENTER);
        return page;
    }

    private void applyJobFilter() {
        int sel = jobFilterBox.getSelectedIndex();
        String q = jobSearchField.getText().trim().toLowerCase();
        if (sel == 0 && q.isEmpty()) {
            jobSorter.setRowFilter(null);
            return;
        }
        JobStatus target = sel > 0 ? JobStatus.values()[sel - 1] : null;
        jobSorter.setRowFilter(new RowFilter<>() {
            @Override
            public boolean include(Entry<? extends JobTableModel, ? extends Integer> e) {
                if (target != null && e.getValue(3) != target) {
                    return false;
                }
                if (q.isEmpty()) {
                    return true;
                }
                for (int col : new int[]{1, 2, 5, 6}) {
                    Object v = e.getValue(col);
                    if (v != null && v.toString().toLowerCase().contains(q)) {
                        return true;
                    }
                }
                return false;
            }
        });
    }

    private void startCampaign() {
        if (recipients.isEmpty()) {
            JOptionPane.showMessageDialog(this, "Chưa có người nhận. Hãy thêm hoặc nhập danh sách ở Bước 2.");
            selectPage(1);
            return;
        }
        SmtpConfig cfg = buildSmtpConfig();
        if (cfg.host.isEmpty() || !RecipientImporter.EMAIL.matcher(cfg.fromEmail).matches()) {
            JOptionPane.showMessageDialog(this, "Vui lòng nhập SMTP Host và Email người gửi hợp lệ ở Bước 1.");
            selectPage(0);
            return;
        }
        if (subjectField.getText().isBlank()) {
            JOptionPane.showMessageDialog(this, "Tiêu đề thư đang trống.");
            selectPage(1);
            return;
        }
        List<File> files = new ArrayList<>();
        for (int i = 0; i < attachModel.size(); i++) {
            files.add(attachModel.get(i));
        }
        Campaign campaign;
        try {
            campaign = Campaign.create(subjectField.getText(), bodyArea.getText(), htmlBox.isSelected(), files);
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this, "Không đọc được tệp đính kèm: " + ex.getMessage());
            return;
        }

        MailEngine.Settings s = new MailEngine.Settings();
        s.maxRpm = ((Number) rpmSpin.getValue()).doubleValue();
        s.minRpm = Math.min(s.maxRpm, ((Number) minRpmSpin.getValue()).doubleValue());
        s.threads = (Integer) threadSpin.getValue();
        s.maxAttempts = (Integer) attemptsSpin.getValue();
        s.latencyThresholdMs = ((Number) latencySpin.getValue()).longValue();
        s.messagesPerConnection = (Integer) perConnSpin.getValue();
        s.retryBaseMs = ((Number) retryBaseSpin.getValue()).longValue() * 1000;
        s.traceSmtp = traceBox.isSelected();

        List<EmailJob> jobs = new ArrayList<>();
        int id = 1;
        for (Recipient r : recipients) {
            jobs.add(new EmailJob(id++, r));
        }

        saveSettings();
        logArea.setText("");
        chart.clear();
        sentWindow.clear();
        jobModel.setJobs(jobs);
        progress.setMaximum(jobs.size());
        progress.setValue(0);

        engine = new MailEngine(cfg, campaign, jobs, s, this);
        engine.start();
        selectPage(2);
        updateButtons();
    }

    private void togglePause() {
        if (engine == null) {
            return;
        }
        if (engine.isPaused()) {
            engine.resume();
        } else {
            engine.pause();
        }
        updateButtons();
    }

    private void updateButtons() {
        boolean running = engine != null && engine.isRunning();
        startBtn.setEnabled(!running);
        pauseBtn.setEnabled(running);
        stopBtn.setEnabled(running);
        exportBtn.setEnabled(engine != null);
        boolean isPaused = running && engine.isPaused();
        pauseBtn.setText(isPaused ? "Tiếp tục" : "Tạm dừng");
        pauseBtn.setIcon(Theme.icon(isPaused ? Theme.Glyph.PLAY : Theme.Glyph.PAUSE, Color.WHITE));
    }

    private void exportReport() {
        MailEngine en = engine;
        if (en == null) {
            return;
        }
        String ts = new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date());
        File dir = new File("reports");
        dir.mkdirs();
        JFileChooser fc = new JFileChooser(dir);
        fc.setSelectedFile(new File(dir, "bao_cao_" + ts + ".csv"));
        if (fc.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        Map<String, String> summary = new LinkedHashMap<>();
        Map<JobStatus, Integer> counts = en.countByStatus();
        summary.put("Thời điểm xuất", new SimpleDateFormat("dd/MM/yyyy HH:mm:ss").format(new Date()));
        summary.put("Tổng số thư", String.valueOf(en.getJobs().size()));
        for (JobStatus s : JobStatus.values()) {
            summary.put(s.label(), String.valueOf(counts.get(s)));
        }
        summary.put("Lượt retry", String.valueOf(en.getRetryCount()));
        summary.put("Sự kiện tắc nghẽn", String.valueOf(en.getController().getCongestionEvents()));
        summary.put("Thời gian chạy (giây)", String.format("%.1f", en.getElapsedMs() / 1000.0));
        summary.put("Độ trễ trung bình (ms)", String.format("%.0f", en.getAverageLatency()));
        summary.put("RPM tối đa cấu hình", String.format("%.0f", en.getSettings().maxRpm));
        summary.put("Tóm tắt", en.buildSummary());
        try {
            ReportExporter.exportCsv(en.getJobs(), fc.getSelectedFile(), summary);
            JOptionPane.showMessageDialog(this, "Đã xuất báo cáo:\n" + fc.getSelectedFile().getAbsolutePath());
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this, "Lỗi xuất báo cáo: " + ex.getMessage());
        }
    }

    // ============================================================ cập nhật UI

    private void refreshUi() {
        StringBuilder sb = new StringBuilder();
        String line;
        int n = 0;
        while (n++ < 1000 && (line = pendingLogs.poll()) != null) {
            sb.append(line).append('\n');
        }
        if (!sb.isEmpty()) {
            logArea.append(sb.toString());
            int len = logArea.getDocument().getLength();
            if (len > 400_000) {
                logArea.replaceRange("", 0, len - 300_000);
            }
            logArea.setCaretPosition(logArea.getDocument().getLength());
        }

        jobModel.refreshIfDirty();
        MailEngine en = engine;
        if (en == null) {
            return;
        }
        Map<JobStatus, Integer> c = en.countByStatus();
        int total = en.getJobs().size();
        int ok = c.get(JobStatus.SUCCESS);
        int fail = c.get(JobStatus.FAILED);
        int sending = c.get(JobStatus.SENDING);
        int pending = c.get(JobStatus.PENDING);
        int deferred = c.get(JobStatus.DEFERRED);
        CongestionController cc = en.getController();

        String rateStr = (ok + fail) == 0 ? "Tỷ lệ: -" : String.format("Tỷ lệ: %.1f%%", ok * 100.0 / (ok + fail));
        kpiSuccess.setValue(String.valueOf(ok));
        kpiSuccess.setSubtext(rateStr + " / tổng " + total);

        kpiActive.setValue(sending + " / " + pending);
        kpiActive.setSubtext("Hàng đợi chính: " + en.getQueue().mainSize());

        kpiDeferred.setValue(String.valueOf(deferred));
        kpiDeferred.setSubtext("Retry: " + en.getQueue().retrySize() + " | Lượt: " + en.getRetryCount());

        kpiFailed.setValue(String.valueOf(fail));
        kpiFailed.setSubtext("Lỗi vĩnh viễn / hết lượt");

        kpiRpm.setValue(String.format("%.1f", cc.getCurrentRpm()));
        kpiRpm.setSubtext(String.format("Giới hạn tối đa: %.0f /phút", cc.getMaxRpm()));

        long pauseMs = cc.getPauseRemainingMs();
        kpiLatency.setValue(String.format("%.0f ms", cc.getEwmaLatency()));
        kpiLatency.setSubtext(pauseMs > 0
                ? String.format("Backoff còn %.1fs | Nghẽn: %d", pauseMs / 1000.0, cc.getCongestionEvents())
                : "Sự kiện tắc nghẽn: " + cc.getCongestionEvents());

        long sec = en.getElapsedMs() / 1000;
        elapsedLabel.setText(String.format("%02d:%02d:%02d", sec / 3600, (sec / 60) % 60, sec % 60));

        if (!en.isRunning()) {
            setPillState("Đã hoàn tất / Dừng", Theme.TEXT_SECONDARY, Theme.NEUTRAL_SOFT);
        } else if (en.isPaused()) {
            setPillState("Tạm dừng", Theme.WARNING_HOVER, Theme.WARNING_SOFT);
        } else {
            switch (cc.getState()) {
                case NORMAL -> setPillState("● Ổn định", Theme.SUCCESS_HOVER, Theme.SUCCESS_SOFT);
                case BACKOFF -> setPillState("● Tắc nghẽn - Backoff", Theme.DANGER, Theme.DANGER_SOFT);
                case RECOVERY -> setPillState("● Phục hồi - AIMD", Theme.WARNING_HOVER, Theme.WARNING_SOFT);
            }
        }

        progress.setMaximum(total);
        progress.setValue(ok + fail);
        progress.setString(String.format("%d / %d thư đã xử lý (%.0f%%)", ok + fail, total,
                total == 0 ? 0 : (ok + fail) * 100.0 / total));
    }

    private void setPillState(String text, Color fg, Color bg) {
        statePill.setStatus(text, fg, bg);
        sidebarStatePill.setStatus(text, fg, bg);
    }

    private void sampleChart() {
        MailEngine en = engine;
        if (en == null || !en.isRunning()) {
            return;
        }
        int sent = en.drainSentSample();
        int errors = en.drainErrorSample();
        sentWindow.addLast(sent);
        while (sentWindow.size() > 10) {
            sentWindow.removeFirst();
        }
        int sum = 0;
        for (int v : sentWindow) {
            sum += v;
        }
        double perMinute = sum * 60.0 / sentWindow.size();
        chart.addSample(perMinute, en.getController().getCurrentRpm(), errors);
    }

    // ===================================================== EngineListener

    @Override
    public void onJobUpdated(EmailJob job) {
        jobModel.markDirty();
    }

    @Override
    public void onLog(String message) {
        pendingLogs.add(message);
    }

    @Override
    public void onFinished(String summary) {
        SwingUtilities.invokeLater(() -> {
            jobModel.markDirty();
            refreshUi();
            updateButtons();
            JOptionPane.showMessageDialog(this, "Chiến dịch kết thúc (" + engine.getStopReason() + ")\n\n"
                    + summary.replace(" | ", "\n"), "Kết quả chiến dịch", JOptionPane.INFORMATION_MESSAGE);
        });
    }

    // ========================================================== tiện ích

    private static void addFormRow(JPanel p, int row, String label, JComponent comp) {
        GridBagConstraints l = new GridBagConstraints();
        l.gridx = 0;
        l.gridy = row;
        l.insets = new Insets(5, 4, 5, 12);
        l.anchor = GridBagConstraints.EAST;
        JLabel lbl = new JLabel(label);
        lbl.setForeground(Theme.TEXT_SECONDARY);
        lbl.setFont(Theme.FONT_LABEL_BOLD);
        p.add(lbl, l);

        GridBagConstraints c = new GridBagConstraints();
        c.gridx = 1;
        c.gridy = row;
        c.insets = new Insets(5, 0, 5, 4);
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        p.add(comp, c);
    }

    private static void addParamCell(JPanel p, int col, int row, String label, JComponent comp) {
        GridBagConstraints l = new GridBagConstraints();
        l.gridx = col * 2;
        l.gridy = row;
        l.insets = new Insets(3, col == 0 ? 2 : 12, 3, 6);
        l.anchor = GridBagConstraints.EAST;
        JLabel lbl = new JLabel(label);
        lbl.setFont(Theme.FONT_SMALL_BOLD);
        lbl.setForeground(Theme.TEXT_SECONDARY);
        p.add(lbl, l);

        GridBagConstraints c = new GridBagConstraints();
        c.gridx = col * 2 + 1;
        c.gridy = row;
        c.insets = new Insets(3, 0, 3, 4);
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        p.add(comp, c);
    }

    private static DocumentListener simpleDocListener(Runnable action) {
        return new DocumentListener() {
            @Override
            public void insertUpdate(DocumentEvent e) {
                action.run();
            }

            @Override
            public void removeUpdate(DocumentEvent e) {
                action.run();
            }

            @Override
            public void changedUpdate(DocumentEvent e) {
                action.run();
            }
        };
    }

    private void loadSettings() {
        if (!SETTINGS_FILE.exists()) {
            applyPreset(0);
            return;
        }
        Properties p = new Properties();
        try (Reader r = new InputStreamReader(new FileInputStream(SETTINGS_FILE), StandardCharsets.UTF_8)) {
            p.load(r);
            hostField.setText(p.getProperty("host", "localhost"));
            portSpin.setValue(Integer.parseInt(p.getProperty("port", "2525")));
            securityBox.setSelectedItem(SmtpConfig.Security.valueOf(p.getProperty("security", "NONE")));
            userField.setText(p.getProperty("username", ""));
            fromField.setText(p.getProperty("from", ""));
            fromNameField.setText(p.getProperty("fromName", ""));
            rpmSpin.setValue(Integer.parseInt(p.getProperty("rpm", "60")));
            threadSpin.setValue(Integer.parseInt(p.getProperty("threads", "3")));
            presetBox.setSelectedIndex(PRESETS.length - 1);
        } catch (Exception ignored) {
            // dùng mặc định
        }
    }

    private void saveSettings() {
        Properties p = new Properties();
        p.setProperty("host", hostField.getText().trim());
        p.setProperty("port", String.valueOf(portSpin.getValue()));
        p.setProperty("security", ((SmtpConfig.Security) securityBox.getSelectedItem()).name());
        p.setProperty("username", userField.getText().trim());
        p.setProperty("from", fromField.getText().trim());
        p.setProperty("fromName", fromNameField.getText().trim());
        p.setProperty("rpm", String.valueOf(rpmSpin.getValue()));
        p.setProperty("threads", String.valueOf(threadSpin.getValue()));
        try (Writer w = new OutputStreamWriter(new FileOutputStream(SETTINGS_FILE), StandardCharsets.UTF_8)) {
            p.store(w, "Mass Mailer client settings (mật khẩu không được lưu)");
        } catch (IOException ignored) {
            // không quan trọng
        }
    }

    private static String defaultBody() {
        File tpl = new File("sample/template.html");
        if (tpl.exists()) {
            try {
                return Files.readString(tpl.toPath(), StandardCharsets.UTF_8);
            } catch (IOException ignored) {
                // dùng mẫu mặc định
            }
        }
        return """
                <html><body style="font-family:Arial,sans-serif">
                <h2 style="color:#1565c0">Xin chào {{name}},</h2>
                <p>Câu lạc bộ trân trọng kính mời bạn tham dự <b>Hội thảo Lập trình Mạng 2026</b>.</p>
                <p>Email đăng ký của bạn: <i>{{email}}</i></p>
                <p>Trân trọng,<br/>Ban tổ chức</p>
                </body></html>
                """;
    }

    // ========================================================= NavButton

    /** Nút điều hướng bên thanh sidebar tối màu. */
    private static class NavButton extends JButton {
        private final JLabel stepBadge;
        private final JLabel titleLbl;
        private final JLabel subLbl;
        private boolean active;
        private boolean hovered;

        NavButton(String step, String title, String subtitle) {
            setLayout(new BorderLayout(10, 0));
            setOpaque(false);
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setBorder(new EmptyBorder(10, 10, 10, 10));
            setMaximumSize(new Dimension(Integer.MAX_VALUE, 56));

            stepBadge = new JLabel(step, SwingConstants.CENTER) {
                @Override
                protected void paintComponent(Graphics g0) {
                    Graphics2D g = (Graphics2D) g0.create();
                    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    g.setColor(active ? Color.WHITE : new Color(51, 65, 85));
                    g.fillOval(0, 0, getWidth(), getHeight());
                    g.dispose();
                    super.paintComponent(g0);
                }
            };
            stepBadge.setPreferredSize(new Dimension(28, 28));
            stepBadge.setFont(Theme.FONT_SMALL_BOLD);
            stepBadge.setForeground(Color.WHITE);

            JPanel badgeWrap = new JPanel(new GridBagLayout());
            badgeWrap.setOpaque(false);
            badgeWrap.add(stepBadge);

            titleLbl = new JLabel(title);
            titleLbl.setFont(Theme.FONT_LABEL_BOLD);
            titleLbl.setForeground(Color.WHITE);

            subLbl = new JLabel(subtitle);
            subLbl.setFont(new Font(Theme.FONT_FAMILY, Font.PLAIN, 11));
            subLbl.setForeground(new Color(148, 163, 184));

            JPanel text = new JPanel(new GridLayout(2, 1, 0, 1));
            text.setOpaque(false);
            text.add(titleLbl);
            text.add(subLbl);

            add(badgeWrap, BorderLayout.WEST);
            add(text, BorderLayout.CENTER);

            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseEntered(MouseEvent e) {
                    hovered = true;
                    repaint();
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    hovered = false;
                    repaint();
                }
            });
        }

        void setActive(boolean active) {
            this.active = active;
            stepBadge.setForeground(active ? Theme.PRIMARY : Color.WHITE);
            subLbl.setForeground(active ? new Color(219, 234, 254) : new Color(148, 163, 184));
            repaint();
        }

        void setSubtitle(String s) {
            subLbl.setText(s);
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            if (active) {
                g.setColor(Theme.PRIMARY);
                g.fillRoundRect(0, 0, getWidth(), getHeight(), 10, 10);
            } else if (hovered) {
                g.setColor(Theme.BG_SIDEBAR_HOVER);
                g.fillRoundRect(0, 0, getWidth(), getHeight(), 10, 10);
            }
            g.dispose();
            super.paintComponent(g0);
        }
    }

    /** Bảng danh sách người nhận. */
    private class RecipientTableModel extends AbstractTableModel {
        private final String[] cols = {"#", "Email", "Tên", "Trường bổ sung"};

        @Override
        public int getRowCount() {
            return recipients.size();
        }

        @Override
        public int getColumnCount() {
            return cols.length;
        }

        @Override
        public String getColumnName(int c) {
            return cols[c];
        }

        @Override
        public Class<?> getColumnClass(int c) {
            return c == 0 ? Integer.class : String.class;
        }

        @Override
        public Object getValueAt(int row, int col) {
            Recipient r = recipients.get(row);
            return switch (col) {
                case 0 -> row + 1;
                case 1 -> r.getEmail();
                case 2 -> r.getName();
                default -> {
                    StringBuilder sb = new StringBuilder();
                    r.getFields().forEach((k, v) -> {
                        if (!k.equals("email") && !k.equals("name") && !k.equals("ten")) {
                            sb.append(k).append('=').append(v).append("; ");
                        }
                    });
                    yield sb.toString();
                }
            };
        }
    }
}
