package massmailer.ui;

import javax.swing.*;
import javax.swing.border.AbstractBorder;
import javax.swing.border.Border;
import javax.swing.border.EmptyBorder;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.JTableHeader;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.RoundRectangle2D;

/**
 * Hệ thống màu sắc, font chữ và các thành phần giao diện hiện đại (thuần Swing/Java2D).
 */
public final class Theme {

    // Bảng màu chủ đạo (Slate + Blue)
    public static final Color BG_CANVAS = new Color(241, 245, 249);     // #F1F5F9
    public static final Color BG_CARD = Color.WHITE;                    // #FFFFFF
    public static final Color BG_SUBTLE = new Color(248, 250, 252);     // #F8FAFC
    public static final Color BG_SIDEBAR = new Color(15, 23, 42);       // #0F172A
    public static final Color BG_SIDEBAR_HOVER = new Color(30, 41, 59); // #1E293B
    public static final Color BG_CONSOLE = new Color(15, 23, 42);       // #0F172A

    public static final Color BORDER = new Color(226, 232, 240);        // #E2E8F0
    public static final Color BORDER_STRONG = new Color(203, 213, 225); // #CBD5E1

    public static final Color TEXT_PRIMARY = new Color(15, 23, 42);     // #0F172A
    public static final Color TEXT_SECONDARY = new Color(71, 85, 105);  // #475569
    public static final Color TEXT_MUTED = new Color(100, 116, 139);    // #64748B
    public static final Color TEXT_ON_DARK = new Color(226, 232, 240);  // #E2E8F0

    public static final Color PRIMARY = new Color(37, 99, 235);         // #2563EB
    public static final Color PRIMARY_HOVER = new Color(29, 78, 216);   // #1D4ED8
    public static final Color PRIMARY_SOFT = new Color(219, 234, 254);  // #DBEAFE

    public static final Color SUCCESS = new Color(22, 163, 74);         // #16A34A
    public static final Color SUCCESS_HOVER = new Color(21, 128, 61);   // #15803D
    public static final Color SUCCESS_SOFT = new Color(220, 252, 231);  // #DCFCE7

    public static final Color WARNING = new Color(217, 119, 6);         // #D97706
    public static final Color WARNING_HOVER = new Color(180, 83, 9);    // #B45309
    public static final Color WARNING_SOFT = new Color(254, 243, 199);  // #FEF3C7

    public static final Color DANGER = new Color(220, 38, 38);          // #DC2626
    public static final Color DANGER_HOVER = new Color(185, 28, 28);    // #B91C1C
    public static final Color DANGER_SOFT = new Color(254, 226, 226);   // #FEE2E2

    public static final Color NEUTRAL_SOFT = new Color(241, 245, 249);

    // Font chữ chuẩn trên Windows / đa nền tảng
    public static final String FONT_FAMILY = pickFont("Segoe UI", "Inter", "SansSerif");
    public static final String MONO_FAMILY = pickFont("Cascadia Mono", "Consolas", Font.MONOSPACED);

    public static final Font FONT_TITLE = new Font(FONT_FAMILY, Font.BOLD, 18);
    public static final Font FONT_SECTION = new Font(FONT_FAMILY, Font.BOLD, 14);
    public static final Font FONT_LABEL = new Font(FONT_FAMILY, Font.PLAIN, 13);
    public static final Font FONT_LABEL_BOLD = new Font(FONT_FAMILY, Font.BOLD, 13);
    public static final Font FONT_SMALL = new Font(FONT_FAMILY, Font.PLAIN, 12);
    public static final Font FONT_SMALL_BOLD = new Font(FONT_FAMILY, Font.BOLD, 12);
    public static final Font FONT_KPI = new Font(FONT_FAMILY, Font.BOLD, 21);
    public static final Font FONT_MONO = new Font(MONO_FAMILY, Font.PLAIN, 12);

    private static boolean defaultsApplied;

    private Theme() {
    }

    private static String pickFont(String... names) {
        String[] available = GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames();
        for (String want : names) {
            for (String a : available) {
                if (a.equalsIgnoreCase(want)) {
                    return a;
                }
            }
        }
        return Font.SANS_SERIF;
    }

    /** Thiết lập font và màu mặc định đồng nhất cho toàn ứng dụng. */
    public static void applyGlobalDefaults() {
        if (defaultsApplied) {
            return;
        }
        defaultsApplied = true;
        UIManager.put("Label.font", FONT_LABEL);
        UIManager.put("Button.font", FONT_LABEL_BOLD);
        UIManager.put("TextField.font", FONT_LABEL);
        UIManager.put("PasswordField.font", FONT_LABEL);
        UIManager.put("ComboBox.font", FONT_LABEL);
        UIManager.put("Spinner.font", FONT_LABEL);
        UIManager.put("CheckBox.font", FONT_LABEL);
        UIManager.put("Table.font", FONT_LABEL);
        UIManager.put("TableHeader.font", FONT_SMALL_BOLD);
        UIManager.put("TabbedPane.font", FONT_LABEL_BOLD);
        UIManager.put("List.font", FONT_LABEL);
        UIManager.put("ToolTip.font", FONT_SMALL);
        UIManager.put("ToolTip.background", BG_SIDEBAR);
        UIManager.put("ToolTip.foreground", Color.WHITE);
        UIManager.put("ToolTip.border", new EmptyBorder(5, 8, 5, 8));
        UIManager.put("OptionPane.messageFont", FONT_LABEL);
        UIManager.put("OptionPane.buttonFont", FONT_LABEL_BOLD);
    }

    // ============================================================== Card Panel

    /** Thẻ bo góc nền trắng có viền mảnh. */
    public static class CardPanel extends JPanel {
        private final int radius;
        private Color fill = BG_CARD;
        private Color stroke = BORDER;

        public CardPanel() {
            this(12, new BorderLayout(10, 10));
        }

        public CardPanel(LayoutManager layout) {
            this(12, layout);
        }

        public CardPanel(int radius, LayoutManager layout) {
            super(layout);
            this.radius = radius;
            setOpaque(false);
            setBorder(new EmptyBorder(14, 16, 14, 16));
        }

        public CardPanel withColors(Color fill, Color stroke) {
            this.fill = fill;
            this.stroke = stroke;
            repaint();
            return this;
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth(), h = getHeight();
            g.setColor(fill);
            g.fillRoundRect(0, 0, w - 1, h - 1, radius, radius);
            if (stroke != null) {
                g.setColor(stroke);
                g.drawRoundRect(0, 0, w - 1, h - 1, radius, radius);
            }
            g.dispose();
            super.paintComponent(g0);
        }
    }

    /** Tạo Card có tiêu đề và mô tả phụ ở đầu thẻ. */
    public static CardPanel titledCard(String title, String subtitle, JComponent content) {
        CardPanel card = new CardPanel(12, new BorderLayout(0, 10));
        JPanel header = new JPanel(new BorderLayout(8, 2));
        header.setOpaque(false);
        header.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createMatteBorder(0, 0, 1, 0, BORDER),
                new EmptyBorder(0, 0, 8, 0)));
        JLabel t = new JLabel(title);
        t.setFont(FONT_SECTION);
        t.setForeground(TEXT_PRIMARY);
        header.add(t, BorderLayout.NORTH);
        if (subtitle != null && !subtitle.isEmpty()) {
            JLabel s = new JLabel(subtitle);
            s.setFont(FONT_SMALL);
            s.setForeground(TEXT_MUTED);
            header.add(s, BorderLayout.SOUTH);
        }
        card.add(header, BorderLayout.NORTH);
        card.add(content, BorderLayout.CENTER);
        return card;
    }

    // =========================================================== Modern Button

    /** Nút bấm phẳng bo góc, hiển thị đẹp đồng nhất trên mọi Look & Feel. */
    public static class ModernButton extends JButton {
        private Color bg;
        private Color hoverBg;
        private Color borderCol;
        private Color fg;
        private boolean hovered;
        private boolean pressed;
        private final int radius;

        public ModernButton(String text, Color bg, Color hoverBg, Color fg, Color borderCol, int radius) {
            super(text);
            this.bg = bg;
            this.hoverBg = hoverBg;
            this.fg = fg;
            this.borderCol = borderCol;
            this.radius = radius;
            setFont(FONT_LABEL_BOLD);
            setForeground(fg);
            setContentAreaFilled(false);
            setFocusPainted(false);
            setBorderPainted(false);
            setOpaque(false);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setBorder(new EmptyBorder(7, 14, 7, 14));

            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseEntered(MouseEvent e) {
                    hovered = true;
                    repaint();
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    hovered = false;
                    pressed = false;
                    repaint();
                }

                @Override
                public void mousePressed(MouseEvent e) {
                    pressed = true;
                    repaint();
                }

                @Override
                public void mouseReleased(MouseEvent e) {
                    pressed = false;
                    repaint();
                }
            });
        }

        public void setPalette(Color bg, Color hoverBg, Color fg, Color borderCol) {
            this.bg = bg;
            this.hoverBg = hoverBg;
            this.fg = fg;
            this.borderCol = borderCol;
            setForeground(fg);
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth(), h = getHeight();
            Color fill;
            if (!isEnabled()) {
                fill = new Color(226, 232, 240);
                setForeground(new Color(148, 163, 184));
            } else {
                setForeground(fg);
                fill = pressed ? hoverBg.darker() : (hovered ? hoverBg : bg);
            }
            g.setColor(fill);
            g.fillRoundRect(0, 0, w - 1, h - 1, radius, radius);
            if (borderCol != null && isEnabled()) {
                g.setColor(borderCol);
                g.drawRoundRect(0, 0, w - 1, h - 1, radius, radius);
            }
            g.dispose();
            super.paintComponent(g0);
        }
    }

    public static ModernButton primaryButton(String text) {
        return new ModernButton(text, PRIMARY, PRIMARY_HOVER, Color.WHITE, null, 8);
    }

    public static ModernButton successButton(String text) {
        return new ModernButton(text, SUCCESS, SUCCESS_HOVER, Color.WHITE, null, 8);
    }

    public static ModernButton warningButton(String text) {
        return new ModernButton(text, WARNING, WARNING_HOVER, Color.WHITE, null, 8);
    }

    public static ModernButton dangerButton(String text) {
        return new ModernButton(text, DANGER, DANGER_HOVER, Color.WHITE, null, 8);
    }

    public static ModernButton secondaryButton(String text) {
        return new ModernButton(text, Color.WHITE, new Color(241, 245, 249), TEXT_PRIMARY, BORDER_STRONG, 8);
    }

    public static ModernButton chipButton(String text) {
        ModernButton b = new ModernButton(text, PRIMARY_SOFT, new Color(191, 219, 254), PRIMARY_HOVER, null, 14);
        b.setFont(FONT_SMALL_BOLD);
        b.setBorder(new EmptyBorder(4, 10, 4, 10));
        return b;
    }

    // ============================================================== Status Pill

    /** Nhãn trạng thái dạng viên thuốc bo tròn. */
    public static class StatusPill extends JLabel {
        private Color bgColor;

        public StatusPill(String text, Color fg, Color bg) {
            super(text, SwingConstants.CENTER);
            this.bgColor = bg;
            setForeground(fg);
            setFont(FONT_SMALL_BOLD);
            setOpaque(false);
            setBorder(new EmptyBorder(4, 12, 4, 12));
        }

        public void setStatus(String text, Color fg, Color bg) {
            setText(text);
            setForeground(fg);
            this.bgColor = bg;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(bgColor);
            g.fillRoundRect(0, 0, getWidth() - 1, getHeight() - 1, getHeight(), getHeight());
            g.dispose();
            super.paintComponent(g0);
        }
    }

    // ================================================================ KPI Card

    /** Thẻ chỉ số nổi bật (KPI) với thanh màu nhấn phía trên. */
    public static class KpiCard extends JPanel {
        private final JLabel titleLabel;
        private final JLabel valueLabel;
        private final JLabel subLabel;
        private Color accent;

        public KpiCard(String title, String initialValue, Color accent) {
            super(new BorderLayout(0, 2));
            this.accent = accent;
            setOpaque(false);
            setBorder(new EmptyBorder(10, 14, 10, 14));

            titleLabel = new JLabel(title);
            titleLabel.setFont(FONT_SMALL_BOLD);
            titleLabel.setForeground(TEXT_MUTED);

            valueLabel = new JLabel(initialValue);
            valueLabel.setFont(FONT_KPI);
            valueLabel.setForeground(accent);

            subLabel = new JLabel(" ");
            subLabel.setFont(new Font(FONT_FAMILY, Font.PLAIN, 11));
            subLabel.setForeground(TEXT_MUTED);

            add(titleLabel, BorderLayout.NORTH);
            add(valueLabel, BorderLayout.CENTER);
            add(subLabel, BorderLayout.SOUTH);
        }

        public void setValue(String value) {
            valueLabel.setText(value);
        }

        public void setSubtext(String text) {
            subLabel.setText(text == null || text.isEmpty() ? " " : text);
        }

        public void setAccent(Color c) {
            this.accent = c;
            valueLabel.setForeground(c);
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            int w = getWidth(), h = getHeight();
            Shape clip = new RoundRectangle2D.Float(0, 0, w - 1, h - 1, 10, 10);
            g.setColor(BG_CARD);
            g.fill(clip);
            g.setClip(clip);
            g.setColor(accent);
            g.fillRect(0, 0, w, 3);
            g.setClip(null);
            g.setColor(BORDER);
            g.draw(clip);
            g.dispose();
            super.paintComponent(g0);
        }
    }

    // ========================================================= Progress Bar

    /** Thanh tiến độ bo tròn mượt mà. */
    public static class ModernProgressBar extends JProgressBar {
        public ModernProgressBar() {
            setStringPainted(true);
            setBorderPainted(false);
            setOpaque(false);
            setPreferredSize(new Dimension(200, 24));
            setFont(FONT_SMALL_BOLD);
        }

        @Override
        protected void paintComponent(Graphics g0) {
            Graphics2D g = (Graphics2D) g0.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            int w = getWidth(), h = getHeight();
            int arc = h;

            g.setColor(new Color(226, 232, 240));
            g.fillRoundRect(0, 0, w, h, arc, arc);

            double pct = getMaximum() > 0 ? Math.min(1.0, (double) getValue() / getMaximum()) : 0;
            int fillW = (int) Math.round(w * pct);
            if (fillW > 0) {
                Color start = pct >= 1.0 ? SUCCESS : PRIMARY;
                Color end = pct >= 1.0 ? new Color(34, 197, 94) : new Color(59, 130, 246);
                g.setPaint(new GradientPaint(0, 0, start, fillW, 0, end));
                g.fillRoundRect(0, 0, Math.max(fillW, arc / 2), h, arc, arc);
            }

            String text = getString();
            if (text != null && !text.isEmpty()) {
                g.setFont(getFont());
                FontMetrics fm = g.getFontMetrics();
                int tx = (w - fm.stringWidth(text)) / 2;
                int ty = (h - fm.getHeight()) / 2 + fm.getAscent();
                g.setColor(pct > 0.45 ? Color.WHITE : TEXT_PRIMARY);
                g.drawString(text, tx, ty);
            }
            g.dispose();
        }
    }

    // ========================================================= Styling Helpers

    public static void styleTextField(JTextField field) {
        field.setFont(FONT_LABEL);
        field.setForeground(TEXT_PRIMARY);
        field.setBackground(Color.WHITE);
        field.setBorder(BorderFactory.createCompoundBorder(
                new RoundedBorder(BORDER_STRONG, 8),
                new EmptyBorder(5, 9, 5, 9)));
        field.setPreferredSize(new Dimension(field.getPreferredSize().width, 33));
    }

    public static void styleSpinner(JSpinner spinner) {
        spinner.setFont(FONT_LABEL);
        spinner.setPreferredSize(new Dimension(Math.max(spinner.getPreferredSize().width, 90), 32));
        spinner.setBorder(new RoundedBorder(BORDER_STRONG, 8));
        JComponent ed = spinner.getEditor();
        if (ed instanceof JSpinner.DefaultEditor de) {
            de.getTextField().setBorder(new EmptyBorder(2, 6, 2, 6));
            de.getTextField().setFont(FONT_LABEL);
        }
    }

    /** Spinner số nguyên không có dấu phân cách hàng nghìn (ví dụ cổng 2525). */
    public static void stylePlainIntSpinner(JSpinner spinner) {
        spinner.setEditor(new JSpinner.NumberEditor(spinner, "#"));
        styleSpinner(spinner);
    }

    public static void styleCombo(JComboBox<?> combo) {
        combo.setFont(FONT_LABEL);
        combo.setBackground(Color.WHITE);
        combo.setPreferredSize(new Dimension(combo.getPreferredSize().width, 33));
    }

    public static void styleCheckBox(JCheckBox cb) {
        cb.setOpaque(false);
        cb.setFont(FONT_LABEL);
        cb.setForeground(TEXT_PRIMARY);
        cb.setFocusPainted(false);
        cb.setBorder(new EmptyBorder(2, 2, 2, 8));
    }

    // ========================================================= Vector Icons

    public enum Glyph { PLAY, PAUSE, STOP, ARROW_RIGHT, FOLDER }

    /** Biểu tượng vector sắc nét (tránh lỗi ô vuông font Unicode trên Windows). */
    public static Icon icon(Glyph glyph, Color color) {
        return new Icon() {
            @Override
            public void paintIcon(Component c, Graphics g0, int x, int y) {
                Graphics2D g = (Graphics2D) g0.create();
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setColor(c.isEnabled() ? color : new Color(148, 163, 184));
                switch (glyph) {
                    case PLAY -> g.fillPolygon(new int[]{x + 2, x + 11, x + 2}, new int[]{y + 1, y + 6, y + 11}, 3);
                    case PAUSE -> {
                        g.fillRoundRect(x + 2, y + 1, 3, 10, 1, 1);
                        g.fillRoundRect(x + 7, y + 1, 3, 10, 1, 1);
                    }
                    case STOP -> g.fillRoundRect(x + 2, y + 2, 8, 8, 2, 2);
                    case ARROW_RIGHT -> {
                        g.setStroke(new BasicStroke(1.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                        g.drawLine(x + 1, y + 6, x + 10, y + 6);
                        g.drawLine(x + 6, y + 2, x + 10, y + 6);
                        g.drawLine(x + 6, y + 10, x + 10, y + 6);
                    }
                    case FOLDER -> {
                        g.fillRoundRect(x + 1, y + 3, 11, 8, 2, 2);
                        g.fillRoundRect(x + 1, y + 1, 5, 3, 2, 2);
                    }
                }
                g.dispose();
            }

            @Override
            public int getIconWidth() {
                return 12;
            }

            @Override
            public int getIconHeight() {
                return 12;
            }
        };
    }

    public static void styleConsole(JTextArea area) {
        area.setEditable(false);
        area.setFont(FONT_MONO);
        area.setBackground(BG_CONSOLE);
        area.setForeground(TEXT_ON_DARK);
        area.setCaretColor(Color.WHITE);
        area.setBorder(new EmptyBorder(10, 12, 10, 12));
    }

    public static JScrollPane cleanScroll(Component view) {
        JScrollPane sp = new JScrollPane(view);
        sp.setBorder(BorderFactory.createLineBorder(BORDER));
        sp.getViewport().setBackground(view.getBackground());
        return sp;
    }

    public static void styleTable(JTable table) {
        table.setFont(FONT_LABEL);
        table.setRowHeight(32);
        table.setShowVerticalLines(false);
        table.setShowHorizontalLines(true);
        table.setGridColor(new Color(241, 245, 249));
        table.setIntercellSpacing(new Dimension(0, 1));
        table.setSelectionBackground(PRIMARY_SOFT);
        table.setSelectionForeground(TEXT_PRIMARY);
        table.setFillsViewportHeight(true);
        table.setBackground(Color.WHITE);

        JTableHeader header = table.getTableHeader();
        header.setFont(FONT_SMALL_BOLD);
        header.setBackground(BG_SUBTLE);
        header.setForeground(TEXT_SECONDARY);
        header.setPreferredSize(new Dimension(header.getPreferredSize().width, 34));
        header.setBorder(BorderFactory.createMatteBorder(0, 0, 1, 0, BORDER));
        header.setReorderingAllowed(false);

        DefaultTableCellRenderer cell = new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable t, Object val, boolean sel, boolean focus, int r, int c) {
                Component comp = super.getTableCellRendererComponent(t, val, sel, focus, r, c);
                setBorder(new EmptyBorder(0, 8, 0, 8));
                if (!sel) {
                    comp.setBackground(r % 2 == 0 ? Color.WHITE : BG_SUBTLE);
                    comp.setForeground(TEXT_PRIMARY);
                }
                return comp;
            }
        };
        table.setDefaultRenderer(Object.class, cell);
        table.setDefaultRenderer(String.class, cell);
        DefaultTableCellRenderer numCell = new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable t, Object val, boolean sel, boolean focus, int r, int c) {
                Component comp = super.getTableCellRendererComponent(t, val, sel, focus, r, c);
                setHorizontalAlignment(SwingConstants.RIGHT);
                setBorder(new EmptyBorder(0, 8, 0, 10));
                if (!sel) {
                    comp.setBackground(r % 2 == 0 ? Color.WHITE : BG_SUBTLE);
                    comp.setForeground(TEXT_SECONDARY);
                }
                return comp;
            }
        };
        table.setDefaultRenderer(Integer.class, numCell);
        table.setDefaultRenderer(Long.class, numCell);
    }

    /** Viền bo góc mảnh. */
    public static class RoundedBorder extends AbstractBorder {
        private final Color color;
        private final int radius;

        public RoundedBorder(Color color, int radius) {
            this.color = color;
            this.radius = radius;
        }

        @Override
        public void paintBorder(Component c, Graphics g0, int x, int y, int w, int h) {
            Graphics2D g = (Graphics2D) g0.create();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(color);
            g.drawRoundRect(x, y, w - 1, h - 1, radius, radius);
            g.dispose();
        }

        @Override
        public Insets getBorderInsets(Component c) {
            return new Insets(1, 1, 1, 1);
        }
    }

    public static Border cardPadding(int top, int left, int bottom, int right) {
        return new EmptyBorder(top, left, bottom, right);
    }
}
