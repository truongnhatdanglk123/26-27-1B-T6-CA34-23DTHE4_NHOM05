package massmailer.model;

import java.text.Normalizer;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Người nhận thư + các trường dữ liệu để cá nhân hóa ({{name}}, {{email}}, {{cong_ty}}...).
 */
public class Recipient {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{\\s*([^{}]+?)\\s*}}");

    private final String email;
    private final String name;
    private final Map<String, String> fields;

    public Recipient(String email, String name) {
        this(email, name, Map.of());
    }

    public Recipient(String email, String name, Map<String, String> extra) {
        this.email = email.trim();
        this.name = name == null ? "" : name.trim();
        Map<String, String> m = new LinkedHashMap<>();
        if (extra != null) {
            extra.forEach((k, v) -> m.put(normalizeKey(k), v == null ? "" : v));
        }
        m.put("email", this.email);
        m.put("name", this.name);
        m.put("ten", this.name);
        this.fields = Collections.unmodifiableMap(m);
    }

    public String getEmail() {
        return email;
    }

    public String getName() {
        return name;
    }

    public Map<String, String> getFields() {
        return fields;
    }

    /** Thay thế {{key}} bằng giá trị tương ứng của người nhận. */
    public String personalize(String template, boolean htmlEscape) {
        if (template == null) {
            return "";
        }
        Matcher m = PLACEHOLDER.matcher(template);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String value = fields.get(normalizeKey(m.group(1)));
            if (value == null) {
                value = m.group(0); // giữ nguyên nếu không có trường
            } else if (htmlEscape) {
                value = escapeHtml(value);
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(value));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    /** "Họ Tên" → "ho_ten" (bỏ dấu, chữ thường) để khớp placeholder linh hoạt. */
    public static String normalizeKey(String key) {
        String s = Normalizer.normalize(key.trim(), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .replace('đ', 'd').replace('Đ', 'D')
                .toLowerCase();
        return s.replaceAll("[^a-z0-9]+", "_").replaceAll("^_+|_+$", "");
    }

    private static String escapeHtml(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    @Override
    public String toString() {
        return name.isEmpty() ? email : name + " <" + email + ">";
    }
}
