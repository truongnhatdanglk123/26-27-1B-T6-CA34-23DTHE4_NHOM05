package massmailer.ui;

import massmailer.model.EmailJob;
import massmailer.model.JobStatus;

import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTable;
import javax.swing.SwingConstants;
import javax.swing.border.EmptyBorder;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.TableCellRenderer;
import java.awt.Color;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;

/** Mô hình bảng hàng đợi. Cập nhật theo lô (đánh dấu dirty, làm mới bằng Swing Timer). */
public class JobTableModel extends AbstractTableModel {

    private static final String[] COLUMNS = {"#", "Email", "Tên", "Trạng thái", "Lần thử",
            "Mã SMTP", "Phản hồi server", "Độ trễ (ms)", "Cập nhật"};
    private final SimpleDateFormat fmt = new SimpleDateFormat("HH:mm:ss");

    private List<EmailJob> jobs = List.of();
    private volatile boolean dirty;

    public void setJobs(List<EmailJob> jobs) {
        this.jobs = jobs;
        fireTableDataChanged();
    }

    public List<EmailJob> getJobs() {
        return jobs;
    }

    public void markDirty() {
        dirty = true;
    }

    /** Gọi trên EDT. */
    public void refreshIfDirty() {
        if (dirty && !jobs.isEmpty()) {
            dirty = false;
            fireTableRowsUpdated(0, jobs.size() - 1);
        }
    }

    @Override
    public int getRowCount() {
        return jobs.size();
    }

    @Override
    public int getColumnCount() {
        return COLUMNS.length;
    }

    @Override
    public String getColumnName(int column) {
        return COLUMNS[column];
    }

    @Override
    public Class<?> getColumnClass(int c) {
        return switch (c) {
            case 0, 4, 5 -> Integer.class;
            case 7 -> Long.class;
            case 3 -> JobStatus.class;
            default -> String.class;
        };
    }

    @Override
    public Object getValueAt(int row, int col) {
        EmailJob j = jobs.get(row);
        return switch (col) {
            case 0 -> j.getId();
            case 1 -> j.getRecipient().getEmail();
            case 2 -> j.getRecipient().getName();
            case 3 -> j.getStatus();
            case 4 -> j.getAttempts();
            case 5 -> j.getLastCode() > 0 ? j.getLastCode() : null;
            case 6 -> j.getLastMessage();
            case 7 -> j.getLatencyMs() >= 0 ? j.getLatencyMs() : null;
            case 8 -> j.getStatus() == JobStatus.PENDING ? "" : fmt.format(new Date(j.getUpdatedAt()));
            default -> "";
        };
    }

    /** Hiển thị trạng thái dạng viên thuốc bo tròn (pill badge) tinh tế. */
    public static class StatusRenderer extends JPanel implements TableCellRenderer {
        private final JLabel badge;
        private Color pillBg = Theme.NEUTRAL_SOFT;

        public StatusRenderer() {
            super(new FlowLayout(FlowLayout.CENTER, 0, 4));
            setOpaque(true);
            badge = new JLabel("", SwingConstants.CENTER) {
                @Override
                protected void paintComponent(Graphics g0) {
                    Graphics2D g = (Graphics2D) g0.create();
                    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    g.setColor(pillBg);
                    g.fillRoundRect(0, 0, getWidth(), getHeight(), getHeight(), getHeight());
                    g.dispose();
                    super.paintComponent(g0);
                }
            };
            badge.setOpaque(false);
            badge.setFont(Theme.FONT_SMALL_BOLD);
            badge.setBorder(new EmptyBorder(3, 10, 3, 10));
            add(badge);
        }

        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected,
                                                       boolean hasFocus, int row, int column) {
            if (isSelected) {
                setBackground(table.getSelectionBackground());
            } else {
                setBackground(row % 2 == 0 ? Color.WHITE : Theme.BG_SUBTLE);
            }
            if (value instanceof JobStatus s) {
                badge.setText(s.label());
                badge.setForeground(foreground(s));
                pillBg = background(s);
            } else {
                badge.setText("");
            }
            return this;
        }
    }

    public static Color foreground(JobStatus s) {
        return switch (s) {
            case PENDING -> Theme.TEXT_SECONDARY;
            case SENDING -> Theme.PRIMARY_HOVER;
            case SUCCESS -> Theme.SUCCESS_HOVER;
            case DEFERRED -> Theme.WARNING_HOVER;
            case FAILED -> Theme.DANGER;
        };
    }

    public static Color background(JobStatus s) {
        return switch (s) {
            case PENDING -> Theme.NEUTRAL_SOFT;
            case SENDING -> Theme.PRIMARY_SOFT;
            case SUCCESS -> Theme.SUCCESS_SOFT;
            case DEFERRED -> Theme.WARNING_SOFT;
            case FAILED -> Theme.DANGER_SOFT;
        };
    }
}
