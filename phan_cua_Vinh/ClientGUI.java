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
import javax.swing.border.TitledBorder;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.table.AbstractTableModel;
import java.awt.*;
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
 * Giao diện Client: cấu hình SMTP, soạn chiến dịch, gửi & giám sát thời gian thực.
 */
public class ClientGUI extends JFrame implements EngineListener {

    private static final File SETTINGS_FILE = new File("massmailer-client.properties");
    private static final String[] PRESETS = {
            "Local Mock Server (localhost:2525)",
            "Gmail - STARTTLS (smtp.gmail.com:587)",
            "Gmail - SSL/TLS (smtp.gmail.com:465)",
            "Mailtrap Sandbox (sandbox.smtp.mailtrap.io:587)",
            "Tùy chỉnh"};

    // ---- cấu hình SMTP
    private final JComboBox<String> presetBox = new JComboBox<>(PRESETS);
    private final JTextField hostField = new JTextField("localhost", 22);
    private final JSpinner portSpin = new JSpinner(new SpinnerNumberModel(2525, 1, 65535, 1));
    private final JComboBox<SmtpConfig.Security> securityBox = new JComboBox<>(SmtpConfig.Security.values());
    private final JTextField userField = new JTextField(22);
    private final JPasswordField passField = new JPasswordField(22);
    private final JTextField fromField = new JTextField("sender@test.local", 22);
    private final JTextField fromNameField = new JTextField("CLB Lập Trình Mạng", 22);
    private final JSpinner timeoutSpin = new JSpinner(new SpinnerNumberModel(15, 1, 300, 1));
    private final JCheckBox trustAllBox = new JCheckBox("Bỏ qua kiểm tra chứng chỉ TLS (chỉ dùng khi thử nghiệm)");

    // ---- chiến dịch
    private final List<Recipient> recipients = new ArrayList<>();
    private final RecipientTableModel recipientModel = new RecipientTableModel();
    private final JLabel recipientCount = new JLabel("0 người nhận");
    private final JTextField subjectField = new JTextField("Thư mời tham dự Hội thảo Lập trình Mạng - {{name}}");
    private final JTextArea bodyArea = new JTextArea();
    private final JCheckBox htmlBox = new JCheckBox("Nội dung HTML", true);
    private final DefaultListModel<File> attachModel = new DefaultListModel<>();

    // ---- gửi & giám sát
    private final JSpinner rpmSpin = new JSpinner(new SpinnerNumberModel(60, 1, 100000, 10));
    private final JSpinner minRpmSpin = new JSpinner(new SpinnerNumberModel(6, 1, 100000, 1));
    private final JSpinner threadSpin = new JSpinner(new SpinnerNumberModel(3, 1, 64, 1));
    private final JSpinner attemptsSpin = new JSpinner(new SpinnerNumberModel(5, 1, 50, 1));
    private final JSpinner latencySpin = new JSpinner(new SpinnerNumberModel(3000, 0, 120000, 500));
    private final JSpinner perConnSpin = new JSpinner(new SpinnerNumberModel(50, 1, 10000, 10));
    private final JSpinner retryBaseSpin = new JSpinner(new SpinnerNumberModel(5, 1, 3600, 1));
    private final JCheckBox traceBox = new JCheckBox("Ghi log hội thoại SMTP (C:/S:)");
    private final JButton startBtn = new JButton("▶ Bắt đầu gửi");
    private final JButton pauseBtn = new JButton("⏸ Tạm dừng");
    private final JButton stopBtn = new JButton("■ Dừng");
    private final JButton exportBtn = new JButton("Xuất báo cáo CSV");

    private final Map<String, JLabel> stat = new LinkedHashMap<>();
    private final JProgressBar progress = new JProgressBar();
    private final RateChartPanel chart = new RateChartPanel("Tốc độ gửi theo thời gian thực",
            "Tốc độ thực tế (email/phút)", "Ngưỡng RPM hiện tại", "Lỗi/giây");
    private final JobTableModel jobModel = new JobTableModel();
    private final JTextArea logArea = new JTextArea();
    private final JTabbedPane mainTabs = new JTabbedPane();

    private final ConcurrentLinkedQueue<String> pendingLogs = new ConcurrentLinkedQueue<>();
    private final ArrayDeque<Integer> sentWindow = new ArrayDeque<>();
    private volatile MailEngine engine;

    public ClientGUI() {
        super("Mass Mailer Client - Gửi Email Hàng Loạt (Queue + Congestion Control)");
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        setSize(1250, 860);
        setLocationRelativeTo(null);

        mainTabs.addTab("1. Cấu hình SMTP", buildConfigTab());
        mainTabs.addTab("2. Chiến dịch & Người nhận", buildCampaignTab());
        mainTabs.addTab("3. Gửi & Giám sát", buildMonitorTab());
        add(mainTabs);

        loadSettings();
        bodyArea.setText(defaultBody());
        updateButtons();

        new Timer(400, e -> refreshUi()).start();
        new Timer(1000, e -> sampleChart()).start();

        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                if (engine != null && engine.isRunning()) {
                    int r = JOptionPane.showConfirmDialog(ClientGUI.this,
                            "Chiến dịch đang chạy. Dừng và thoát?", "Thoát", JOptionPane.YES_NO_OPTION);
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

    // ================================================================ TAB 1

    private JComponent buildConfigTab() {
        JPanel form = new JPanel(new GridBagLayout());
        form.setBorder(new TitledBorder("Thông tin SMTP Server"));
        int r = 0;
        addRow(form, r++, "Cấu hình mẫu:", presetBox);
        addRow(form, r++, "SMTP Host:", hostField);
        addRow(form, r++, "Cổng (Port):", portSpin);
        addRow(form, r++, "Bảo mật:", securityBox);
        addRow(form, r++, "Tên đăng nhập:", userField);
        addRow(form, r++, "Mật khẩu / App Password:", passField);
        addRow(form, r++, "Email người gửi (From):", fromField);
        addRow(form, r++, "Tên người gửi:", fromNameField);
        addRow(form, r++, "Timeout (giây):", timeoutSpin);
        addRow(form, r++, "", trustAllBox);

        JButton testBtn = new JButton("Kiểm tra kết nối");
        testBtn.addActionListener(e -> testConnection(testBtn));
        addRow(form, r++, "", testBtn);

        presetBox.addActionListener(e -> applyPreset(presetBox.getSelectedIndex()));

        JTextArea help = new JTextArea("""
                HƯỚNG DẪN
                • Local Mock Server: chạy "run-server.bat" trước, để trống tên đăng nhập (hoặc test/test nếu server bật AUTH).
                • Gmail: bật xác minh 2 bước và tạo "Mật khẩu ứng dụng" (App Password) tại myaccount.google.com/apppasswords.
                  Tên đăng nhập = địa chỉ Gmail, From phải trùng địa chỉ Gmail. Gmail giới hạn ~500 thư/ngày với tài khoản thường.
                • Mailtrap: lấy Username/Password trong mục SMTP Settings của Inbox.
                • STARTTLS: kết nối TCP thường rồi nâng cấp TLS bằng lệnh STARTTLS (cổng 587).
                  SSL/TLS: bắt tay TLS ngay khi mở kết nối (cổng 465).
                """);
        help.setEditable(false);
        help.setLineWrap(true);
        help.setWrapStyleWord(true);
        help.setBackground(new Color(250, 250, 240));
        help.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));

        JPanel p = new JPanel(new BorderLayout(10, 10));
        p.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        JPanel north = new JPanel(new FlowLayout(FlowLayout.LEFT));
        north.add(form);
        p.add(north, BorderLayout.NORTH);
        p.add(new JScrollPane(help), BorderLayout.CENTER);
        return p;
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
        StringBuilder transcript = new StringBuilder();
        new SwingWorker<String, Void>() {
            @Override
            protected String doInBackground() {
                SmtpClient client = new SmtpClient(cfg, line -> transcript.append(line).append('\n'));
                long t0 = System.currentTimeMillis();
                try {
                    client.connect();
                    String ext = String.join(", ", client.getExtensions().keySet());
                    client.quit();
                    return "✔ Kết nối thành công tới " + cfg + " trong " + (System.currentTimeMillis() - t0)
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
                    JTextArea ta = new JTextArea(result + "\n\n--- Hội thoại SMTP ---\n" + transcript, 20, 70);
                    ta.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
                    ta.setEditable(false);
                    JOptionPane.showMessageDialog(ClientGUI.this, new JScrollPane(ta), "Kiểm tra kết nối",
                            result.startsWith("✔") ? JOptionPane.INFORMATION_MESSAGE : JOptionPane.ERROR_MESSAGE);
                } catch (Exception ex) {
                    JOptionPane.showMessageDialog(ClientGUI.this, ex.toString());
                }
            }
        }.execute();
    }

    // ================================================================ TAB 2

    private JComponent buildCampaignTab() {
        // --- danh sách người nhận
        JTable table = new JTable(recipientModel);
        table.setAutoCreateRowSorter(true);
        table.getColumnModel().getColumn(0).setMaxWidth(60);

        JButton importBtn = new JButton("Nhập CSV/Excel...");
        JButton addBtn = new JButton("Thêm thủ công...");
        JButton genBtn = new JButton("Tạo dữ liệu thử...");
        JButton delBtn = new JButton("Xóa dòng chọn");
        JButton clearBtn = new JButton("Xóa tất cả");
        importBtn.addActionListener(e -> importRecipients());
        addBtn.addActionListener(e -> addManual());
        genBtn.addActionListener(e -> generateTestRecipients());
        delBtn.addActionListener(e -> {
            int[] rows = table.getSelectedRows();
            List<Recipient> remove = new ArrayList<>();
            for (int v : rows) {
                remove.add(recipients.get(table.convertRowIndexToModel(v)));
            }
            recipients.removeAll(remove);
            recipientsChanged();
        });
        clearBtn.addActionListener(e -> {
            recipients.clear();
            recipientsChanged();
        });

        JPanel tools = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 4));
        tools.add(importBtn);
        tools.add(addBtn);
        tools.add(genBtn);
        tools.add(delBtn);
        tools.add(clearBtn);

        JPanel left = new JPanel(new BorderLayout(4, 4));
        left.setBorder(new TitledBorder("Danh sách người nhận"));
        left.add(tools, BorderLayout.NORTH);
        left.add(new JScrollPane(table), BorderLayout.CENTER);
        recipientCount.setFont(recipientCount.getFont().deriveFont(Font.BOLD));
        left.add(recipientCount, BorderLayout.SOUTH);

        // --- nội dung thư
        bodyArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
        bodyArea.setLineWrap(true);
        bodyArea.setWrapStyleWord(true);

        JPanel subjectRow = new JPanel(new BorderLayout(6, 0));
        subjectRow.add(new JLabel("Tiêu đề:"), BorderLayout.WEST);
        subjectRow.add(subjectField, BorderLayout.CENTER);

        JButton previewBtn = new JButton("Xem trước");
        previewBtn.addActionListener(e -> preview(table));
        JButton loadTplBtn = new JButton("Mở mẫu từ file...");
        loadTplBtn.addActionListener(e -> loadTemplate());
        JPanel optRow = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
        optRow.add(htmlBox);
        optRow.add(loadTplBtn);
        optRow.add(previewBtn);
        optRow.add(new JLabel("<html><i>Cá nhân hóa: {{name}}, {{email}} hoặc {{tên_cột}} trong file CSV</i></html>"));

        JPanel top = new JPanel(new GridLayout(2, 1, 4, 4));
        top.add(subjectRow);
        top.add(optRow);

        // --- đính kèm
        JList<File> attachList = new JList<>(attachModel);
        attachList.setVisibleRowCount(3);
        JButton addAtt = new JButton("Đính kèm tệp...");
        JButton delAtt = new JButton("Bỏ tệp");
        addAtt.addActionListener(e -> {
            JFileChooser fc = new JFileChooser();
            fc.setMultiSelectionEnabled(true);
            if (fc.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                for (File f : fc.getSelectedFiles()) {
                    attachModel.addElement(f);
                }
            }
        });
        delAtt.addActionListener(e -> {
            for (File f : attachList.getSelectedValuesList()) {
                attachModel.removeElement(f);
            }
        });
        JPanel attBtns = new JPanel(new GridLayout(2, 1, 4, 4));
        attBtns.add(addAtt);
        attBtns.add(delAtt);
        JPanel attach = new JPanel(new BorderLayout(4, 4));
        attach.setBorder(new TitledBorder("Tệp đính kèm"));
        attach.add(new JScrollPane(attachList), BorderLayout.CENTER);
        attach.add(attBtns, BorderLayout.EAST);

        JPanel right = new JPanel(new BorderLayout(6, 6));
        right.setBorder(new TitledBorder("Nội dung thư"));
        right.add(top, BorderLayout.NORTH);
        right.add(new JScrollPane(bodyArea), BorderLayout.CENTER);
        right.add(attach, BorderLayout.SOUTH);

        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, right);
        split.setResizeWeight(0.42);
        split.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        return split;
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
                    added, res.invalid(), dup));
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this, "Lỗi đọc file: " + ex.getMessage(), "Lỗi", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void addManual() {
        JTextArea ta = new JTextArea(12, 50);
        ta.setText("nguyenvana@example.com, Nguyễn Văn A\n");
        int r = JOptionPane.showConfirmDialog(this, new Object[]{
                "Mỗi dòng một người nhận theo dạng: email, tên", new JScrollPane(ta)},
                "Thêm người nhận", JOptionPane.OK_CANCEL_OPTION);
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
        JSpinner count = new JSpinner(new SpinnerNumberModel(200, 1, 100000, 50));
        JCheckBox bounce = new JCheckBox("Chèn ~2% địa chỉ lỗi (bounce) để minh họa lỗi vĩnh viễn 550", true);
        int r = JOptionPane.showConfirmDialog(this, new Object[]{"Số lượng người nhận thử nghiệm:", count, bounce},
                "Tạo dữ liệu thử (dùng với Local Mock Server)", JOptionPane.OK_CANCEL_OPTION);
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
            recipients.add(new Recipient(email, name, Map.of("ma_sv", "SV" + (20000 + k))));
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
        recipientCount.setText(recipients.size() + " người nhận");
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
            r = new Recipient("nguyenvana@example.com", "Nguyễn Văn A");
        }
        String subject = r.personalize(subjectField.getText(), false);
        String body = r.personalize(bodyArea.getText(), htmlBox.isSelected());
        JEditorPane pane = new JEditorPane(htmlBox.isSelected() ? "text/html" : "text/plain", body);
        pane.setEditable(false);
        pane.setCaretPosition(0);
        JScrollPane sp = new JScrollPane(pane);
        sp.setPreferredSize(new Dimension(720, 500));
        JOptionPane.showMessageDialog(this, new Object[]{"Gửi tới: " + r, "Tiêu đề: " + subject, sp},
                "Xem trước thư", JOptionPane.PLAIN_MESSAGE);
    }

    // ================================================================ TAB 3

    private JComponent buildMonitorTab() {
        // --- tham số
        JPanel params = new JPanel(new GridBagLayout());
        params.setBorder(new TitledBorder("Điều tiết lưu lượng & Kiểm soát tắc nghẽn"));
        int c = 0;
        addCell(params, 0, c, "RPM tối đa (email/phút):", rpmSpin);
        addCell(params, 1, c++, "RPM tối thiểu:", minRpmSpin);
        addCell(params, 0, c, "Số luồng gửi:", threadSpin);
        addCell(params, 1, c++, "Số lần thử tối đa:", attemptsSpin);
        addCell(params, 0, c, "Ngưỡng độ trễ (ms, 0=tắt):", latencySpin);
        addCell(params, 1, c++, "Số thư / kết nối TCP:", perConnSpin);
        addCell(params, 0, c, "Retry cơ sở (giây):", retryBaseSpin);
        GridBagConstraints g = gbc(c, 2);
        g.gridwidth = 2;
        params.add(traceBox, g);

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
        startBtn.setFont(startBtn.getFont().deriveFont(Font.BOLD, 14f));

        JPanel buttons = new JPanel(new GridLayout(4, 1, 4, 4));
        buttons.add(startBtn);
        buttons.add(pauseBtn);
        buttons.add(stopBtn);
        buttons.add(exportBtn);

        // --- thống kê
        JPanel stats = new JPanel(new GridLayout(4, 4, 8, 2));
        stats.setBorder(new TitledBorder("Thống kê"));
        String[] keys = {"Tổng", "Chờ gửi", "Đang gửi", "Thành công", "Tạm hoãn", "Thất bại", "Tỷ lệ thành công",
                "Lượt retry", "RPM hiện tại", "Trạng thái", "Tạm dừng còn", "Độ trễ TB (EWMA)",
                "Hàng đợi chính", "Hàng đợi retry", "Sự kiện tắc nghẽn", "Thời gian chạy"};
        for (String k : keys) {
            JLabel v = new JLabel("-");
            v.setFont(v.getFont().deriveFont(Font.BOLD, 13f));
            JPanel cell = new JPanel(new BorderLayout());
            JLabel name = new JLabel(k + ": ");
            name.setForeground(Color.DARK_GRAY);
            cell.add(name, BorderLayout.WEST);
            cell.add(v, BorderLayout.CENTER);
            stats.add(cell);
            stat.put(k, v);
        }
        colorStat("Thành công", JobStatus.SUCCESS);
        colorStat("Thất bại", JobStatus.FAILED);
        colorStat("Tạm hoãn", JobStatus.DEFERRED);
        colorStat("Đang gửi", JobStatus.SENDING);

        progress.setStringPainted(true);

        JPanel topRow = new JPanel(new BorderLayout(8, 8));
        topRow.add(params, BorderLayout.CENTER);
        topRow.add(buttons, BorderLayout.EAST);

        JPanel north = new JPanel(new BorderLayout(6, 6));
        north.add(topRow, BorderLayout.NORTH);
        north.add(stats, BorderLayout.CENTER);
        north.add(progress, BorderLayout.SOUTH);

        // --- bảng + log
        JTable jobTable = new JTable(jobModel);
        jobTable.setAutoCreateRowSorter(true);
        jobTable.setDefaultRenderer(JobStatus.class, new JobTableModel.StatusRenderer());
        jobTable.getColumnModel().getColumn(0).setMaxWidth(60);
        jobTable.getColumnModel().getColumn(1).setPreferredWidth(200);
        jobTable.getColumnModel().getColumn(6).setPreferredWidth(320);
        logArea.setEditable(false);
        logArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));

        JTabbedPane lower = new JTabbedPane();
        lower.addTab("Hàng đợi (Message Queue)", new JScrollPane(jobTable));
        lower.addTab("Nhật ký", new JScrollPane(logArea));

        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, chart, lower);
        split.setResizeWeight(0.4);

        JPanel p = new JPanel(new BorderLayout(6, 6));
        p.setBorder(BorderFactory.createEmptyBorder(6, 6, 6, 6));
        p.add(north, BorderLayout.NORTH);
        p.add(split, BorderLayout.CENTER);
        return p;
    }

    private void colorStat(String key, JobStatus s) {
        stat.get(key).setForeground(JobTableModel.foreground(s));
    }

    private void startCampaign() {
        if (recipients.isEmpty()) {
            JOptionPane.showMessageDialog(this, "Chưa có người nhận. Vào tab \"Chiến dịch\" để nhập danh sách.");
            mainTabs.setSelectedIndex(1);
            return;
        }
        SmtpConfig cfg = buildSmtpConfig();
        if (cfg.host.isEmpty() || !RecipientImporter.EMAIL.matcher(cfg.fromEmail).matches()) {
            JOptionPane.showMessageDialog(this, "Vui lòng nhập SMTP Host và Email người gửi hợp lệ.");
            mainTabs.setSelectedIndex(0);
            return;
        }
        if (subjectField.getText().isBlank()) {
            JOptionPane.showMessageDialog(this, "Tiêu đề thư đang trống.");
            mainTabs.setSelectedIndex(1);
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
        mainTabs.setSelectedIndex(2);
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
        pauseBtn.setText(running && engine.isPaused() ? "▶ Tiếp tục" : "⏸ Tạm dừng");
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
            JOptionPane.showMessageDialog(this, "Đã xuất báo cáo: " + fc.getSelectedFile().getAbsolutePath());
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this, "Lỗi xuất báo cáo: " + ex.getMessage());
        }
    }

    // ============================================================ cập nhật UI

    private void refreshUi() {
        // log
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
        int ok = c.get(JobStatus.SUCCESS), fail = c.get(JobStatus.FAILED);
        CongestionController cc = en.getController();
        set("Tổng", total);
        set("Chờ gửi", c.get(JobStatus.PENDING));
        set("Đang gửi", c.get(JobStatus.SENDING));
        set("Thành công", ok);
        set("Tạm hoãn", c.get(JobStatus.DEFERRED));
        set("Thất bại", fail);
        set("Tỷ lệ thành công", (ok + fail) == 0 ? "-" : String.format("%.1f %%", ok * 100.0 / (ok + fail)));
        set("Lượt retry", en.getRetryCount());
        set("RPM hiện tại", String.format("%.1f / %.0f", cc.getCurrentRpm(), cc.getMaxRpm()));
        set("Trạng thái", en.isRunning() ? (en.isPaused() ? "Tạm dừng" : cc.getState().toString()) : "Đã dừng");
        set("Tạm dừng còn", cc.getPauseRemainingMs() > 0 ? String.format("%.1f s", cc.getPauseRemainingMs() / 1000.0) : "0");
        set("Độ trễ TB (EWMA)", String.format("%.0f ms", cc.getEwmaLatency()));
        set("Hàng đợi chính", en.getQueue().mainSize());
        set("Hàng đợi retry", en.getQueue().retrySize());
        set("Sự kiện tắc nghẽn", cc.getCongestionEvents());
        long sec = en.getElapsedMs() / 1000;
        set("Thời gian chạy", String.format("%02d:%02d:%02d", sec / 3600, (sec / 60) % 60, sec % 60));

        JLabel state = stat.get("Trạng thái");
        state.setForeground(switch (cc.getState()) {
            case NORMAL -> new Color(46, 125, 50);
            case BACKOFF -> new Color(198, 40, 40);
            case RECOVERY -> new Color(230, 81, 0);
        });

        progress.setMaximum(total);
        progress.setValue(ok + fail);
        progress.setString(String.format("%d / %d đã xử lý (%.0f%%)", ok + fail, total,
                total == 0 ? 0 : (ok + fail) * 100.0 / total));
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

    private void set(String key, Object value) {
        stat.get(key).setText(String.valueOf(value));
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
                    + summary.replace(" | ", "\n"), "Kết quả", JOptionPane.INFORMATION_MESSAGE);
        });
    }

    // ========================================================== tiện ích

    private static void addRow(JPanel p, int row, String label, JComponent comp) {
        GridBagConstraints l = gbc(row, 0);
        l.anchor = GridBagConstraints.EAST;
        p.add(new JLabel(label), l);
        GridBagConstraints c = gbc(row, 1);
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        p.add(comp, c);
    }

    private static void addCell(JPanel p, int col, int row, String label, JComponent comp) {
        GridBagConstraints l = gbc(row, col * 2);
        l.anchor = GridBagConstraints.EAST;
        p.add(new JLabel(label), l);
        GridBagConstraints c = gbc(row, col * 2 + 1);
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 1;
        p.add(comp, c);
    }

    private static GridBagConstraints gbc(int row, int col) {
        GridBagConstraints g = new GridBagConstraints();
        g.gridx = col;
        g.gridy = row;
        g.insets = new Insets(3, 5, 3, 5);
        g.anchor = GridBagConstraints.WEST;
        return g;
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
