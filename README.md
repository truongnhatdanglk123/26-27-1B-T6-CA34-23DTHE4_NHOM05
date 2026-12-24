# Phần mềm Gửi Email Hàng Loạt (Mass Mailer) có cơ chế Queue và Kiểm soát Tắc nghẽn (Java)

- **Đồ án môn học:** Lập trình Mạng Máy Tính
- **Mã lớp:** `26-27-1B-T6-CA34-23DTHE4` (Lớp `23DTHE4`)
- **Nhóm:** `NHOM05`
- **Tên Repository:** `26-27-1B-T6-CA34-23DTHE4_NHOM05`
- **Ngôn ngữ:** Java chuẩn (JDK 17+, không cần thư viện ngoài / Maven)

## 1. Các giao thức & kỹ thuật đã cài đặt
- **TCP/IP (`java.net.Socket`, `ServerSocket`)**: Kết nối tin cậy, hỗ trợ tái sử dụng phiên TCP cho nhiều email liên tiếp.
- **SMTP (RFC 5321)**: Tự viết đầy đủ cả phía Client (`SmtpClient`) và Local Mock Server (`MockSmtpServer`) với các lệnh `EHLO/HELO`, `STARTTLS`, `AUTH PLAIN/LOGIN`, `MAIL FROM`, `RCPT TO`, `DATA` (có dot-stuffing), `RSET`, `NOOP`, `QUIT`.
- **TLS / STARTTLS (`javax.net.ssl.SSLSocket`)**: Hỗ trợ mã hóa đường truyền kết nối tới SMTP Server thực tế như Gmail (`587` STARTTLS, `465` SSL/TLS) và Mailtrap.
- **MIME (RFC 2045–2049, RFC 2047)**: Hỗ trợ tiêu đề & nội dung tiếng Việt UTF-8, `multipart/alternative` (text + HTML) và `multipart/mixed` cho tệp đính kèm.
- **Message Queue 2 tầng (`MailQueue`)**:
  - Hàng đợi chính FIFO (`LinkedBlockingDeque`) cho thư chờ gửi.
  - Hàng đợi thử lại (`DelayQueue`) cho thư lỗi tạm thời (4xx / timeout).
- **Điều tiết lưu lượng & Kiểm soát tắc nghẽn (`TokenBucket` + `CongestionController`)**:
  - **Token Bucket**: Giới hạn tốc độ gửi (email/phút - RPM) chống gửi dồn (burst).
  - **AIMD & Exponential Backoff**: Khi nhận mã quá tải `421/450/451/452` hoặc lỗi mạng/timeout → giảm RPM còn 50% (Multiplicative Decrease) và tạm dừng toàn cục theo cấp số nhân có jitter; khi gửi ổn định trở lại → tăng dần tốc độ (Additive Increase) về ngưỡng cấu hình; tự giảm tốc nhẹ khi độ trễ EWMA vượt ngưỡng.

## 2. Cấu trúc mã nguồn
```text
src/massmailer/
├── Main.java                  # Điểm vào chính (client / server / both / test)
├── StressTest.java            # Chương trình kiểm thử tải tự động
├── smtp/
│   ├── SmtpConfig.java        # Cấu hình máy chủ SMTP & bảo mật
│   ├── SmtpReply.java         # Đối tượng phản hồi SMTP (hỗ trợ nhiều dòng)
│   ├── SmtpException.java     # Phân loại lỗi 4xx (tạm thời), 5xx (vĩnh viễn), lỗi mạng
│   └── SmtpClient.java        # SMTP Client viết trên TCP/SSL Socket
├── mime/
│   └── MimeMessageBuilder.java # Tạo gói tin MIME UTF-8 / HTML / đính kèm
├── model/
│   ├── JobStatus.java         # Trạng thái: Chờ gửi, Đang gửi, Thành công, Tạm hoãn, Thất bại
│   ├── Recipient.java         # Người nhận & cá nhân hóa {{name}}, {{email}}, {{ten_cot}}
│   ├── EmailJob.java          # Tác vụ gửi thư (implements Delayed cho Retry Queue)
│   └── Campaign.java          # Nội dung chiến dịch & tệp đính kèm
├── core/
│   ├── TokenBucket.java       # Thuật toán Token Bucket điều tiết RPM
│   ├── CongestionController.java # Kiểm soát tắc nghẽn (AIMD + Backoff + EWMA)
│   ├── MailQueue.java         # Hàng đợi FIFO + Retry DelayQueue thread-safe
│   ├── EngineListener.java    # Giao diện nhận sự kiện từ Engine
│   └── MailEngine.java        # Bộ máy gửi đa luồng (Worker Pool)
├── io/
│   ├── RecipientImporter.java # Đọc danh sách từ CSV (UTF-8) & Excel (.xlsx)
│   └── ReportExporter.java    # Xuất báo cáo kết quả ra file CSV
├── server/
│   ├── ServerConfig.java      # Cấu hình Rate Limit, lỗi 421/450/451, độ trễ giả lập
│   └── MockSmtpServer.java    # Local SMTP Server giả lập đa luồng, lưu .eml & log
└── ui/
    ├── RateChartPanel.java    # Biểu đồ tốc độ thời gian thực (Java2D)
    ├── JobTableModel.java     # Bảng theo dõi trạng thái từng email
    ├── ClientGUI.java         # Giao diện Client (3 tab: Cấu hình, Chiến dịch, Giám sát)
    └── ServerGUI.java         # Giao diện Mock SMTP Server
```

## 3. Hướng dẫn biên dịch & chạy
Yêu cầu: đã cài đặt JDK 17 trở lên (hiện máy đang có JDK 22).

- **Biên dịch**: chạy `build.bat`
- **Chạy cả Server và Client để demo**: chạy `run-both.bat`
- **Chạy riêng từng thành phần**: `run-server.bat` hoặc `run-client.bat`
- **Chạy kiểm thử tải tự động (Stress Test)**: `run-stresstest.bat`

## 4. Kịch bản demo kiểm soát tắc nghẽn
1. Mở `run-both.bat` → bên cửa sổ **Server**, nhấn **Khởi động Server** (mặc định giới hạn `30` thư/phút, cửa sổ `10s`, chế độ `450` hoặc `421`).
2. Bên cửa sổ **Client**:
   - Tab **1. Cấu hình SMTP**: giữ mặc định `Local Mock Server (localhost:2525)`, nhấn **Kiểm tra kết nối**.
   - Tab **2. Chiến dịch**: nhập `sample/recipients.csv` hoặc nhấn **Tạo dữ liệu thử...** (ví dụ `100` người nhận, có chèn địa chỉ `bounce` để xem lỗi 550).
   - Tab **3. Gửi & Giám sát**: đặt **RPM tối đa = `120`** (cao hơn ngưỡng `30` của server), nhấn **Bắt đầu gửi**.
3. Quan sát biểu đồ và bảng hàng đợi:
   - Server trả mã `450`/`421` khi tốc độ vượt ngưỡng.
   - Client tự động chuyển trạng thái sang **Tắc nghẽn - Backoff**, giảm RPM một nửa, đưa thư lỗi vào **Hàng đợi retry**, sau đó phục hồi dần (**Additive Increase**).
   - Sau khi xong, nhấn **Xuất báo cáo CSV** và mở thư mục `mailbox/` bên Server để kiểm tra các file `.eml` đã nhận.

## 5. Bảng Thống Kê Đóng Góp Thành Viên

| MSSV | Họ và Tên | Công việc đã thực hiện | Merge Requests |
| :--- | :--- | :--- | :--- |
| `2380600497` | Trương Nhật Đăng *(Nhóm trưởng)* | Khởi tạo dự án, SMTP Client (`SmtpClient`, TLS/STARTTLS, AUTH), StressTest & tích hợp | `#1` *(đang mở)* |
| `2380601449` | Nguyễn Trọng Nghĩa | Local Mock SMTP Server (Rate Limit `421/450/451`) & Giao diện Server (`ServerGUI`) | *(đang thực hiện)* |
| `2380614694` | Nguyễn Kim Trung Nguyên | Bộ định dạng MIME UTF-8/HTML/Đính kèm, Model, Import CSV/XLSX & Export báo cáo | *(đang thực hiện)* |
| `2380601907` | Trần Thọ Sáng | Hàng đợi 2 tầng (FIFO/Retry), `TokenBucket`, AIMD `CongestionController` & `MailEngine` | *(đang thực hiện)* |
| `2380602551` | Hồ Thái Vinh | Biểu đồ tốc độ thời gian thực Java2D (`RateChartPanel`), bảng trạng thái & `ClientGUI` | *(đang thực hiện)* |

