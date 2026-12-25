package massmailer.ui;

import javax.swing.BorderFactory;
import javax.swing.JPanel;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Stroke;

/**
 * Biểu đồ đường thời gian thực (tự vẽ bằng Java2D, không cần thư viện ngoài).
 * Hai đường giá trị (A: tốc độ thực tế, B: ngưỡng) + cột đỏ biểu diễn số lỗi mỗi giây.
 */
public class RateChartPanel extends JPanel {

    private static final int CAPACITY = 180; // 3 phút, mỗi mẫu 1 giây
    private static final Color COLOR_A = new Color(33, 150, 243);
    private static final Color COLOR_B = new Color(255, 152, 0);
    private static final Color COLOR_ERR = new Color(229, 57, 53, 170);

    private final String title;
    private final String nameA;
    private final String nameB;
    private final String nameErr;

    private final double[] a = new double[CAPACITY];
    private final double[] b = new double[CAPACITY];
    private final int[] err = new int[CAPACITY];
    private int size;
    private int head; // vị trí ghi tiếp theo (vòng tròn)

    public RateChartPanel(String title, String nameA, String nameB, String nameErr) {
        this.title = title;
        this.nameA = nameA;
        this.nameB = nameB;
        this.nameErr = nameErr;
        setBackground(Color.WHITE);
        setPreferredSize(new Dimension(600, 230));
        setBorder(BorderFactory.createLineBorder(new Color(220, 220, 220)));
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

    private int index(int i) { // i = 0 là mẫu cũ nhất
        return (head - size + i + CAPACITY) % CAPACITY;
    }

    @Override
    protected synchronized void paintComponent(Graphics g0) {
        super.paintComponent(g0);
        Graphics2D g = (Graphics2D) g0.create();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

        int left = 55, right = 15, top = 30, bottom = 28;
        int w = getWidth() - left - right;
        int h = getHeight() - top - bottom;
        if (w < 50 || h < 40) {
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

        // tiêu đề
        g.setFont(getFont().deriveFont(Font.BOLD, 13f));
        g.setColor(new Color(50, 50, 50));
        g.drawString(title, left, 18);

        // lưới + nhãn trục Y
        g.setFont(getFont().deriveFont(11f));
        FontMetrics fm = g.getFontMetrics();
        for (int i = 0; i <= 5; i++) {
            int y = top + h - (int) (h * i / 5.0);
            g.setColor(new Color(235, 235, 235));
            g.drawLine(left, y, left + w, y);
            g.setColor(Color.GRAY);
            String lbl = String.format("%.0f", max * i / 5);
            g.drawString(lbl, left - 6 - fm.stringWidth(lbl), y + 4);
        }
        // trục X (giây)
        for (int s = 0; s <= CAPACITY; s += 30) {
            int x = left + (int) (w * s / (double) (CAPACITY - 1));
            g.setColor(new Color(235, 235, 235));
            g.drawLine(x, top, x, top + h);
            g.setColor(Color.GRAY);
            String lbl = "-" + (CAPACITY - s) + "s";
            if (s == CAPACITY) {
                lbl = "bây giờ";
            }
            g.drawString(lbl, Math.min(x - fm.stringWidth(lbl) / 2, left + w - fm.stringWidth(lbl)), top + h + 16);
        }
        g.setColor(Color.LIGHT_GRAY);
        g.drawRect(left, top, w, h);

        double dx = w / (double) (CAPACITY - 1);
        int offset = CAPACITY - size;

        // cột lỗi (dùng 30% chiều cao dưới cùng, thang riêng)
        g.setColor(COLOR_ERR);
        int barW = Math.max(2, (int) dx - 1);
        for (int i = 0; i < size; i++) {
            int e = err[index(i)];
            if (e > 0) {
                int bh = Math.max(3, (int) (h * 0.3 * e / maxErr));
                int x = left + (int) ((offset + i) * dx) - barW / 2;
                g.fillRect(x, top + h - bh, barW, bh);
            }
        }

        // đường B (nét đứt)
        Stroke old = g.getStroke();
        g.setStroke(new BasicStroke(2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 1f, new float[]{6f, 4f}, 0f));
        g.setColor(COLOR_B);
        drawSeries(g, b, left, top, h, dx, offset, max);
        // đường A
        g.setStroke(new BasicStroke(2.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(COLOR_A);
        drawSeries(g, a, left, top, h, dx, offset, max);
        g.setStroke(old);

        // chú thích
        int lx = left + w - 10;
        lx = legend(g, lx, COLOR_ERR, nameErr + " (max " + maxErr + ")", true);
        lx = legend(g, lx, COLOR_B, nameB, false);
        legend(g, lx, COLOR_A, nameA, false);
        g.dispose();
    }

    private void drawSeries(Graphics2D g, double[] data, int left, int top, int h, double dx, int offset, double max) {
        int px = -1, py = -1;
        for (int i = 0; i < size; i++) {
            int x = left + (int) ((offset + i) * dx);
            int y = top + h - (int) (h * data[index(i)] / max);
            if (px >= 0) {
                g.drawLine(px, py, x, y);
            }
            px = x;
            py = y;
        }
    }

    /** Vẽ một mục chú thích từ phải sang trái, trả về toạ độ x kế tiếp. */
    private int legend(Graphics2D g, int rightX, Color c, String text, boolean box) {
        FontMetrics fm = g.getFontMetrics();
        int tw = fm.stringWidth(text);
        int x = rightX - tw;
        g.setColor(new Color(60, 60, 60));
        g.drawString(text, x, 18);
        g.setColor(c);
        if (box) {
            g.fillRect(x - 14, 9, 10, 10);
        } else {
            g.fillRect(x - 18, 13, 14, 3);
        }
        return x - 32;
    }

    private static double niceCeil(double v) {
        double exp = Math.pow(10, Math.floor(Math.log10(v)));
        double f = v / exp;
        double nice = f <= 1 ? 1 : f <= 2 ? 2 : f <= 2.5 ? 2.5 : f <= 5 ? 5 : 10;
        return nice * exp;
    }
}
