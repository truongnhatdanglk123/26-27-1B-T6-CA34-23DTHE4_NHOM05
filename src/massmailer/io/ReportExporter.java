package massmailer.io;

import massmailer.model.EmailJob;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Map;

/** Xuất báo cáo kết quả gửi ra CSV (UTF-8 có BOM để Excel hiển thị đúng tiếng Việt). */
public final class ReportExporter {

    private ReportExporter() {
    }

    public static void exportCsv(List<EmailJob> jobs, File file, Map<String, String> summary) throws IOException {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
        File parent = file.getAbsoluteFile().getParentFile();
        if (parent != null) {
            parent.mkdirs();
        }
        try (Writer w = new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8)) {
            w.write('\uFEFF');
            w.write("STT,Email,Tên,Trạng thái,Số lần thử,Mã SMTP,Phản hồi server,Độ trễ (ms),Thời gian cập nhật\r\n");
            int i = 1;
            for (EmailJob j : jobs) {
                w.write(String.join(",",
                        String.valueOf(i++),
                        csv(j.getRecipient().getEmail()),
                        csv(j.getRecipient().getName()),
                        csv(j.getStatus().label()),
                        String.valueOf(j.getAttempts()),
                        j.getLastCode() > 0 ? String.valueOf(j.getLastCode()) : "",
                        csv(j.getLastMessage()),
                        j.getLatencyMs() >= 0 ? String.valueOf(j.getLatencyMs()) : "",
                        csv(fmt.format(new Date(j.getUpdatedAt())))));
                w.write("\r\n");
            }
            if (summary != null && !summary.isEmpty()) {
                w.write("\r\nTỔNG KẾT\r\n");
                for (Map.Entry<String, String> e : summary.entrySet()) {
                    w.write(csv(e.getKey()) + "," + csv(e.getValue()) + "\r\n");
                }
            }
        }
    }

    private static String csv(String s) {
        if (s == null) {
            return "";
        }
        if (s.contains(",") || s.contains("\"") || s.contains("\n") || s.contains("\r")) {
            return "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }
}
