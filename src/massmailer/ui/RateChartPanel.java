package massmailer.ui;

import javax.swing.JPanel;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Stroke;
import java.awt.geom.Path2D;

/**
 * Biểu đồ đường thời gian thực hiện đại (thuần Java2D):
 * đường tốc độ thực tế có tô bóng gradient, đường ngưỡng nét đứt và cột lỗi bo góc.
 */
public class RateChartPanel extends JPanel {

    private static final int CAPACITY = 180; // 3 phút, mỗi mẫu 1 giây
    private static final Color COLOR_A = Theme.PRIMARY;
    private static final Color COLOR_A_FILL_TOP = new Color(37, 99, 235, 58);
    private static final Color COLOR_A_FILL_BOT = new Color(37, 99, 235, 4);
    private static final Color COLOR_B = Theme.WARNING;
    private static final Color COLOR_ERR = new Color(239, 68, 68, 175);
    private static final Color GRID = new Color(241, 245, 249);

    private final String title;
    private final String nameA;
    private final String nameB;
    private final String nameErr;

    private final double[] a = new double[CAPACITY];
    private final double[] b = new double[CAPACITY];
    private final int[] err = new int[CAPACITY];
    private int size;
    private int head;

    public RateChartPanel(String title, String nameA, String nameB, String nameErr) {
        this.title = title;
        this.nameA = nameA;
        this.nameB = nameB;
        this.nameErr = nameErr;
        setOpaque(false);
        setPreferredSize(new Dimension(600, 235));
    }

    public synchronized void addSample(double valueA, double valueB, int errors) {
        a[head] = valueA;
        b[head] = valueB;
        err[head] = errors;
        head = (head + 1) % CAPACITY;
        if (size < CAPACITY) {
            size++;
        }
        repaint();
    }

    public synchronized void clear() {
        size = 0;
        head = 0;
        repaint();
    }

    private int index(int i) {
        return (head - size + i + CAPACITY) % CAPACITY;
    }

    @Override
    protected synchronized void paintComponent(Graphics g0) {
        super.paintComponent(g0);
        Graphics2D g = (Graphics2D) g0.create();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

        int pw = getWidth(), ph = getHeight();
        // Nền thẻ bo góc
        g.setColor(Theme.BG_CARD);
        g.fillRoundRect(0, 0, pw - 1, ph - 1, 12, 12);
        g.setColor(Theme.BORDER);
        g.drawRoundRect(0, 0, pw - 1, ph - 1, 12, 12);

        int left = 56, right = 18, top = 40, bottom = 30;
        int w = pw - left - right;
        int h = ph - top - bottom;
        if (w < 60 || h < 50) {
            g.dispose();
            return;
        }

        double max = 10;
        int maxErr = 1;
        for (int i = 0; i < size; i++) {
            int k = index(i);
            max = Math.max(max, Math.max(a[k], b[k]));
            maxErr = Math.max(maxErr, err[k]);
        }
        max = niceCeil(max * 1.15);

        // Tiêu đề + giá trị trực tiếp
        g.setFont(Theme.FONT_SECTION);
        g.setColor(Theme.TEXT_PRIMARY);
        g.drawString(title, 16, 25);

        // Chú thích góc phải
        g.setFont(new Font(Theme.FONT_FAMILY, Font.PLAIN, 11));
        int lx = pw - 16;
        lx = legend(g, lx, COLOR_ERR, nameErr + (size > 0 ? " (max " + maxErr + ")" : ""), true);
        lx = legend(g, lx, COLOR_B, nameB, false);
        legend(g, lx, COLOR_A, nameA, false);

        // Lưới ngang + trục Y
        FontMetrics fm = g.getFontMetrics();
        for (int i = 0; i <= 4; i++) {
            int y = top + h - (int) (h * i / 4.0);
            g.setColor(i == 0 ? Theme.BORDER : GRID);
            g.drawLine(left, y, left + w, y);
            g.setColor(Theme.TEXT_MUTED);
            String lbl = String.format("%.0f", max * i / 4.0);
            g.drawString(lbl, left - 8 - fm.stringWidth(lbl), y + 4);
        }

        // Lưới dọc + trục X
        for (int s = 0; s <= CAPACITY; s += 30) {
            int x = left + (int) (w * s / (double) (CAPACITY - 1));
            g.setColor(GRID);
            g.drawLine(x, top, x, top + h);
            g.setColor(Theme.TEXT_MUTED);
            String lbl = (s == CAPACITY) ? "hiện tại" : ("-" + (CAPACITY - s) + "s");
            int tx = Math.max(left, Math.min(x - fm.stringWidth(lbl) / 2, left + w - fm.stringWidth(lbl)));
            g.drawString(lbl, tx, top + h + 17);
        }

        if (size == 0) {
            g.setFont(Theme.FONT_LABEL);
            g.setColor(Theme.TEXT_MUTED);
            String hint = "Chưa có dữ liệu — bấm Bắt đầu để theo dõi biểu đồ thời gian thực";
            g.drawString(hint, left + (w - g.getFontMetrics().stringWidth(hint)) / 2, top + h / 2);
            g.dispose();
            return;
        }

        double dx = w / (double) (CAPACITY - 1);
        int offset = CAPACITY - size;

        // Cột lỗi bo nhẹ
        g.setColor(COLOR_ERR);
        int barW = Math.max(3, (int) dx - 1);
        for (int i = 0; i < size; i++) {
            int e = err[index(i)];
            if (e > 0) {
                int bh = Math.max(4, (int) (h * 0.32 * e / maxErr));
                int x = left + (int) ((offset + i) * dx) - barW / 2;
                g.fillRoundRect(x, top + h - bh, barW, bh, 3, 3);
            }
        }

        // Vùng tô gradient dưới đường A
        if (size >= 2) {
            Path2D.Double area = new Path2D.Double();
            double firstX = left + offset * dx;
            area.moveTo(firstX, top + h);
            for (int i = 0; i < size; i++) {
                double x = left + (offset + i) * dx;
                double y = top + h - (h * a[index(i)] / max);
                area.lineTo(x, y);
            }
            double lastX = left + (offset + size - 1) * dx;
            area.lineTo(lastX, top + h);
            area.closePath();
            g.setPaint(new GradientPaint(0, top, COLOR_A_FILL_TOP, 0, top + h, COLOR_A_FILL_BOT));
            g.fill(area);
        }

        Stroke old = g.getStroke();
        // Đường B (ngưỡng, nét đứt)
        g.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 1f, new float[]{6f, 4f}, 0f));
        g.setColor(COLOR_B);
        drawSeries(g, b, left, top, h, dx, offset, max);

        // Đường A (tốc độ thực tế)
        g.setStroke(new BasicStroke(2.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(COLOR_A);
        drawSeries(g, a, left, top, h, dx, offset, max);
        g.setStroke(old);

        // Điểm chấm đầu mút hiện tại của đường A
        int lastIdx = index(size - 1);
        int lxDot = left + (int) ((offset + size - 1) * dx);
        int lyDot = top + h - (int) (h * a[lastIdx] / max);
        g.setColor(Color.WHITE);
        g.fillOval(lxDot - 5, lyDot - 5, 10, 10);
        g.setColor(COLOR_A);
        g.fillOval(lxDot - 3, lyDot - 3, 6, 6);

        g.dispose();
    }

    private void drawSeries(Graphics2D g, double[] data, int left, int top, int h, double dx, int offset, double max) {
        if (size < 2) {
            return;
        }
        Path2D.Double path = new Path2D.Double();
        for (int i = 0; i < size; i++) {
            double x = left + (offset + i) * dx;
            double y = top + h - (h * data[index(i)] / max);
            if (i == 0) {
                path.moveTo(x, y);
            } else {
                path.lineTo(x, y);
            }
        }
        g.draw(path);
    }

    private int legend(Graphics2D g, int rightX, Color c, String text, boolean box) {
        FontMetrics fm = g.getFontMetrics();
        int tw = fm.stringWidth(text);
        int x = rightX - tw;
        g.setColor(Theme.TEXT_SECONDARY);
        g.drawString(text, x, 24);
        g.setColor(c);
        if (box) {
            g.fillRoundRect(x - 14, 15, 9, 9, 3, 3);
        } else {
            g.fillRoundRect(x - 18, 19, 13, 3, 2, 2);
        }
        return x - 28;
    }

    private static double niceCeil(double v) {
        double exp = Math.pow(10, Math.floor(Math.log10(v)));
        double f = v / exp;
        double nice = f <= 1 ? 1 : f <= 2 ? 2 : f <= 2.5 ? 2.5 : f <= 5 ? 5 : 10;
        return nice * exp;
    }
}
