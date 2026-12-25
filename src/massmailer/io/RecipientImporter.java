package massmailer.io;

import massmailer.model.Recipient;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Đọc danh sách người nhận từ CSV (UTF-8, phân cách , ; hoặc tab) hoặc Excel .xlsx
 * (tự phân tích định dạng Office Open XML bằng java.util.zip + DOM, không cần thư viện ngoài).
 * <p>
 * Dòng đầu có thể là tiêu đề cột: cột chứa "email" là địa chỉ, cột "name"/"tên"/"họ tên"
 * là tên; các cột còn lại thành trường cá nhân hóa {{ten_cot}}.
 */
public final class RecipientImporter {

    public static final Pattern EMAIL =
            Pattern.compile("^[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}$");

    public record Result(List<Recipient> recipients, int invalid, int duplicates) {
    }

    private RecipientImporter() {
    }

    public static Result importFile(File file) throws IOException {
        String name = file.getName().toLowerCase();
        List<List<String>> rows;
        if (name.endsWith(".xlsx")) {
            rows = readXlsx(file);
        } else if (name.endsWith(".xls")) {
            throw new IOException("Định dạng .xls (Excel 97-2003) không được hỗ trợ. Hãy lưu lại dưới dạng .xlsx hoặc .csv");
        } else {
            rows = parseCsv(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
        }
        return fromRows(rows, Set.of());
    }

    /** Phân tích văn bản dán vào (mỗi dòng: email, tên). */
    public static Result parseText(String text, Set<String> existingEmails) {
        return fromRows(parseCsv(text), existingEmails);
    }

    // ------------------------------------------------------------------ CSV

    static List<List<String>> parseCsv(String text) {
        if (text.startsWith("\uFEFF")) {
            text = text.substring(1);
        }
        int nl = text.indexOf('\n');
        String firstLine = nl >= 0 ? text.substring(0, nl) : text;
        char delim = detectDelimiter(firstLine);

        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        cell.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    cell.append(c);
                }
            } else if (c == '"') {
                inQuotes = true;
            } else if (c == delim) {
                row.add(cell.toString().trim());
                cell.setLength(0);
            } else if (c == '\n' || c == '\r') {
                if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                    i++;
                }
                row.add(cell.toString().trim());
                cell.setLength(0);
                addRow(rows, row);
                row = new ArrayList<>();
            } else {
                cell.append(c);
            }
        }
        row.add(cell.toString().trim());
        addRow(rows, row);
        return rows;
    }

    private static void addRow(List<List<String>> rows, List<String> row) {
        for (String s : row) {
            if (!s.isEmpty()) {
                rows.add(row);
                return;
            }
        }
    }

    private static char detectDelimiter(String line) {
        int comma = count(line, ','), semi = count(line, ';'), tab = count(line, '\t');
        if (tab > comma && tab > semi) {
            return '\t';
        }
        return semi > comma ? ';' : ',';
    }

    private static int count(String s, char c) {
        int n = 0;
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) == c) {
                n++;
            }
        }
        return n;
    }

    // ----------------------------------------------------------------- XLSX

    static List<List<String>> readXlsx(File file) throws IOException {
        try (ZipFile zip = new ZipFile(file)) {
            DocumentBuilder db = newBuilder();
            List<String> shared = new ArrayList<>();
            ZipEntry sharedEntry = zip.getEntry("xl/sharedStrings.xml");
            if (sharedEntry != null) {
                Document doc = parse(db, zip, sharedEntry);
                NodeList sis = doc.getElementsByTagNameNS("*", "si");
                for (int i = 0; i < sis.getLength(); i++) {
                    NodeList ts = ((Element) sis.item(i)).getElementsByTagNameNS("*", "t");
                    StringBuilder sb = new StringBuilder();
                    for (int k = 0; k < ts.getLength(); k++) {
                        sb.append(ts.item(k).getTextContent());
                    }
                    shared.add(sb.toString());
                }
            }

            String sheetName = zip.stream().map(ZipEntry::getName)
                    .filter(n -> n.matches("xl/worksheets/sheet\\d+\\.xml"))
                    .min((a, b) -> Integer.compare(sheetNo(a), sheetNo(b)))
                    .orElseThrow(() -> new IOException("Không tìm thấy sheet trong file Excel"));
            Document sheet = parse(db, zip, zip.getEntry(sheetName));

            List<List<String>> rows = new ArrayList<>();
            NodeList rowNodes = sheet.getElementsByTagNameNS("*", "row");
            for (int r = 0; r < rowNodes.getLength(); r++) {
                List<String> cells = new ArrayList<>();
                NodeList cs = ((Element) rowNodes.item(r)).getElementsByTagNameNS("*", "c");
                for (int c = 0; c < cs.getLength(); c++) {
                    Element cell = (Element) cs.item(c);
                    String ref = cell.getAttribute("r");
                    int col = ref.isEmpty() ? cells.size() : columnIndex(ref);
                    String type = cell.getAttribute("t");
                    String value;
                    if ("inlineStr".equals(type)) {
                        value = cell.getTextContent();
                    } else {
                        NodeList vs = cell.getElementsByTagNameNS("*", "v");
                        value = vs.getLength() > 0 ? vs.item(0).getTextContent() : "";
                        if ("s".equals(type) && !value.isEmpty()) {
                            value = shared.get(Integer.parseInt(value.trim()));
                        }
                    }
                    while (cells.size() < col) {
                        cells.add("");
                    }
                    if (col < cells.size()) {
                        cells.set(col, value.trim());
                    } else {
                        cells.add(value.trim());
                    }
                }
                addRow(rows, cells);
            }
            return rows;
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Lỗi đọc file Excel: " + e.getMessage(), e);
        }
    }

    private static DocumentBuilder newBuilder() throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        f.setExpandEntityReferences(false);
        return f.newDocumentBuilder();
    }

    private static Document parse(DocumentBuilder db, ZipFile zip, ZipEntry e) throws Exception {
        try (InputStream in = zip.getInputStream(e)) {
            return db.parse(in);
        }
    }

    private static int sheetNo(String name) {
        return Integer.parseInt(name.replaceAll("\\D", ""));
    }

    /** "C12" → 2 (cột A = 0). */
    private static int columnIndex(String ref) {
        int col = 0;
        for (int i = 0; i < ref.length(); i++) {
            char ch = ref.charAt(i);
            if (!Character.isLetter(ch)) {
                break;
            }
            col = col * 26 + (Character.toUpperCase(ch) - 'A' + 1);
        }
        return col - 1;
    }

    // ------------------------------------------------------------- chuẩn hóa

    static Result fromRows(List<List<String>> rows, Set<String> existingEmails) {
        if (rows.isEmpty()) {
            return new Result(Collections.emptyList(), 0, 0);
        }
        List<String> first = rows.get(0);
        int emailCol = -1, nameCol = -1;
        for (int i = 0; i < first.size(); i++) {
            String h = Recipient.normalizeKey(first.get(i));
            if (emailCol < 0 && (h.equals("email") || h.equals("e_mail") || h.equals("mail")
                    || h.contains("email"))) {
                emailCol = i;
            } else if (nameCol < 0 && (h.equals("name") || h.equals("ten") || h.equals("ho_ten")
                    || h.equals("ho_va_ten") || h.equals("fullname") || h.equals("full_name")
                    || h.equals("ten_nguoi_nhan"))) {
                nameCol = i;
            }
        }
        boolean hasHeader = emailCol >= 0 && !EMAIL.matcher(first.get(emailCol)).matches();
        List<String> headers = new ArrayList<>();
        if (!hasHeader) {
            emailCol = 0;
            for (int i = 0; i < first.size(); i++) {
                if (EMAIL.matcher(first.get(i)).matches()) {
                    emailCol = i;
                    break;
                }
            }
            nameCol = (emailCol == 0) ? 1 : 0;
            int maxCols = rows.stream().mapToInt(List::size).max().orElse(0);
            for (int i = 0; i < maxCols; i++) {
                headers.add("col" + (i + 1));
            }
        } else {
            for (String h : first) {
                headers.add(Recipient.normalizeKey(h));
            }
        }

        List<Recipient> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String e : existingEmails) {
            seen.add(e.toLowerCase());
        }
        int invalid = 0, dup = 0;
        for (int r = hasHeader ? 1 : 0; r < rows.size(); r++) {
            List<String> row = rows.get(r);
            String email = emailCol < row.size() ? row.get(emailCol).trim() : "";
            if (!EMAIL.matcher(email).matches()) {
                invalid++;
                continue;
            }
            if (!seen.add(email.toLowerCase())) {
                dup++;
                continue;
            }
            String name = nameCol >= 0 && nameCol < row.size() ? row.get(nameCol) : "";
            Map<String, String> extra = new LinkedHashMap<>();
            for (int c = 0; c < row.size() && c < headers.size(); c++) {
                if (c != emailCol && c != nameCol && !headers.get(c).isEmpty()) {
                    extra.put(headers.get(c), row.get(c));
                }
            }
            out.add(new Recipient(email, name, extra));
        }
        return new Result(out, invalid, dup);
    }
}
