package massmailer.ui;

import massmailer.model.EmailJob;
import massmailer.model.JobStatus;

import javax.swing.JTable;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.Color;
import java.awt.Component;
import java.awt.Font;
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

    /** Tô màu cột trạng thái. */
    public static class StatusRenderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(JTable table, Object value, boolean isSelected,
                                                       boolean hasFocus, int row, int column) {
            Component c = super.getTableCellRendererComponent(table, value, isSelected, hasFocus, row, column);
            if (value instanceof JobStatus s) {
                c.setFont(c.getFont().deriveFont(Font.BOLD));
                if (!isSelected) {
                    c.setBackground(background(s));
                    c.setForeground(foreground(s));
                }
            }
            return c;
        }
    }

    public static Color foreground(JobStatus s) {
        return switch (s) {
            case PENDING -> new Color(97, 97, 97);
            case SENDING -> new Color(21, 101, 192);
            case SUCCESS -> new Color(46, 125, 50);
            case DEFERRED -> new Color(230, 81, 0);
            case FAILED -> new Color(198, 40, 40);
        };
    }

    public static Color background(JobStatus s) {
        return switch (s) {
            case PENDING -> new Color(245, 245, 245);
            case SENDING -> new Color(227, 242, 253);
            case SUCCESS -> new Color(232, 245, 233);
            case DEFERRED -> new Color(255, 243, 224);
            case FAILED -> new Color(255, 235, 238);
        };
    }
}
