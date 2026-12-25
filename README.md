# Mass Mailer – Phần mềm Gửi Email Hàng Loạt có cơ chế Queue và Kiểm soát Tắc nghẽn

| Thông tin | Chi tiết |
| :--- | :--- |
| **Môn học** | Lập trình Mạng Máy Tính |
| **Mã lớp** | `26-27-1B-T6-CA34-23DTHE4` (Lớp `23DTHE4`) |
| **Nhóm** | `NHOM05` |
| **Nhóm trưởng** | Trương Nhật Đăng – `2380600497` |
| **Ngôn ngữ** | Java (JDK 17+), chỉ dùng thư viện chuẩn – không cần Maven/Gradle |
| **Hạn báo cáo** | 08/01 |

---

## 1. Giới thiệu

Gửi đồng thời hàng trăm, hàng nghìn email trong thời gian ngắn dễ làm quá tải mạng, nghẽn máy chủ SMTP hoặc khiến địa chỉ gửi bị đánh dấu spam. Đề tài xây dựng phần mềm gửi email hàng loạt theo mô hình **Client – Server**, phía Client tích hợp hai cơ chế cốt lõi:

- **Hàng đợi (Queue):** email được xếp vào hàng đợi FIFO và xử lý bất đồng bộ bằng nhiều luồng, không làm treo giao diện. Thư lỗi tạm thời được chuyển sang **Retry Queue**.
- **Kiểm soát tắc nghẽn (Congestion Control):** giới hạn tốc độ bằng **Token Bucket**; khi server trả mã quá tải (`421`, `450`, `451`) hoặc độ trễ tăng cao, Client tự **giảm tốc (Exponential Backoff)** và **tăng dần (Additive Increase)** khi mạng ổn định trở lại.

Phía Server là một **Local SMTP Server giả lập** có giới hạn tốc độ nhận để kiểm chứng thuật toán.

## 2. Giao thức & kỹ thuật sử dụng

| Giao thức / Kỹ thuật | Cài đặt trong dự án |
| :--- | :--- |
| **TCP/IP** | `java.net.Socket`, `ServerSocket`; tái sử dụng một kết nối TCP cho nhiều email |
| **SMTP (RFC 5321)** | Tự cài đặt cả Client và Server: `EHLO/HELO`, `AUTH PLAIN/LOGIN`, `MAIL FROM`, `RCPT TO`, `DATA` (dot-stuffing), `RSET`, `NOOP`, `QUIT` |
| **TLS / STARTTLS** | `javax.net.ssl.SSLSocket`: STARTTLS cổng `587`, SSL/TLS cổng `465` (Gmail, Mailtrap) |
| **MIME (RFC 2045–2049, 2047)** | Tiêu đề & nội dung tiếng Việt UTF-8, `multipart/alternative` (Text + HTML), `multipart/mixed` (đính kèm) |
| **Đa luồng & Hàng đợi** | `ExecutorService`, `LinkedBlockingDeque` (FIFO), `DelayQueue` (Retry) |
| **Điều tiết lưu lượng** | Token Bucket (email/phút – RPM) |
| **Kiểm soát tắc nghẽn** | AIMD: giảm 50% + Exponential Backoff có jitter khi gặp `421/450/451/452`/timeout; tăng tuyến tính khi ổn định; theo dõi độ trễ EWMA |

## 3. Chức năng

### Client
- Cấu hình SMTP: Local Mock Server, Gmail (587/465), Mailtrap hoặc tùy chỉnh; kiểm tra kết nối.
- Quản lý chiến dịch: nhập người nhận thủ công hoặc từ **CSV / Excel (.xlsx)**, soạn nội dung Text/HTML, cá nhân hóa `{{name}}`, `{{email}}`, `{{ten_cot}}`, đính kèm tệp.
- Hàng đợi theo dõi trạng thái thời gian thực: **Chờ gửi → Đang gửi → Thành công / Tạm hoãn / Thất bại**.
- Cấu hình RPM tối đa/tối thiểu, số luồng, số lần thử lại, ngưỡng độ trễ (thay đổi được khi đang gửi).
- Biểu đồ tốc độ gửi thời gian thực, thống kê tỷ lệ thành công, **xuất báo cáo CSV**.

### Server (Mock SMTP Server)
- Tiếp nhận kết nối TCP đa luồng, phản hồi tuần tự các lệnh SMTP chuẩn.
- Giới hạn tốc độ nhận theo cửa sổ trượt; vượt ngưỡng trả `450` (giữ kết nối) hoặc `421` (đóng kết nối).
- Giới hạn số kết nối đồng thời, giả lập lỗi ngẫu nhiên `451`, độ trễ xử lý, địa chỉ không tồn tại `550`.
- Lưu email nhận được thành file `.eml` (thư mục `mailbox/`) và ghi log lưu lượng (`logs/server.log`).

## 4. Kiến trúc hệ thống

```mermaid
flowchart LR
    UI["ClientGUI"] --> ENG["MailEngine"]
    ENG --> Q["MailQueue: FIFO + Retry"]
    Q --> W["Worker Threads"]
    W --> CC["CongestionController + TokenBucket"]
    CC --> SC["SmtpClient (TCP/TLS)"]
    SC -->|"SMTP"| SV["MockSmtpServer / Gmail / Mailtrap"]
    SV -->|"250 / 4xx / 5xx"| SC
    SC -->|"4xx, timeout"| CC
    SV --> MB["mailbox/*.eml + logs"]
```

## 5. Cấu trúc mã nguồn

```text
src/massmailer/
├── smtp/
│   ├── SmtpConfig.java            # Cấu hình host, port, bảo mật, tài khoản
│   ├── SmtpReply.java             # Phản hồi SMTP (hỗ trợ nhiều dòng)
│   ├── SmtpException.java         # Phân loại lỗi 4xx / 5xx / lỗi mạng
│   └── SmtpClient.java            # SMTP Client trên TCP/SSL Socket
├── mime/
│   └── MimeMessageBuilder.java    # Đóng gói thư MIME UTF-8 / HTML / đính kèm
├── model/
│   ├── JobStatus.java             # Trạng thái email
│   ├── Recipient.java             # Người nhận & cá nhân hóa nội dung
│   ├── EmailJob.java              # Tác vụ gửi (implements Delayed cho Retry Queue)
│   └── Campaign.java              # Nội dung chiến dịch & tệp đính kèm
├── core/
│   ├── MailQueue.java             # Hàng đợi FIFO + Retry DelayQueue
│   ├── TokenBucket.java           # Điều tiết tốc độ gửi
│   ├── CongestionController.java  # AIMD + Exponential Backoff + EWMA
│   ├── EngineListener.java        # Giao diện nhận sự kiện từ Engine
│   └── MailEngine.java            # Bộ máy gửi đa luồng
├── io/
│   ├── RecipientImporter.java     # Đọc CSV / Excel (.xlsx)
│   └── ReportExporter.java        # Xuất báo cáo CSV
├── server/
│   ├── ServerConfig.java          # Cấu hình Rate Limit, mã lỗi, độ trễ
│   └── MockSmtpServer.java        # SMTP Server giả lập
└── ui/
    ├── RateChartPanel.java        # Biểu đồ tốc độ thời gian thực (Java2D)
    ├── JobTableModel.java         # Bảng trạng thái hàng đợi
    ├── ClientGUI.java             # Giao diện Client (3 tab)
    └── ServerGUI.java             # Giao diện Server
sample/
├── recipients.csv                 # Danh sách người nhận mẫu
└── template.html                  # Mẫu nội dung email HTML
```

> [!NOTE]
> `Main.java` (điểm khởi chạy), `StressTest.java` (kiểm thử tải) và các script `run-*.bat` sẽ được bổ sung ở **Tuần 5**.

## 6. Hướng dẫn biên dịch & chạy

**Yêu cầu:** JDK 17 trở lên.

```bat
:: Biên dịch toàn bộ mã nguồn vào thư mục bin\
build.bat
```

Sau khi hoàn thiện Tuần 5:

| Lệnh | Mô tả |
| :--- | :--- |
| `run-both.bat` | Mở đồng thời Server và Client để demo |
| `run-server.bat` | Chỉ mở Mock SMTP Server |
| `run-client.bat` | Chỉ mở Client |
| `run-stresstest.bat` | Chạy kiểm thử tải tự động trên console |

**Gửi qua Gmail:** bật xác minh 2 bước, tạo *Mật khẩu ứng dụng* tại https://myaccount.google.com/apppasswords, chọn cấu hình `Gmail - STARTTLS (587)`.

## 7. Kịch bản demo kiểm soát tắc nghẽn

1. Mở **Server** → nhấn **Khởi động Server** (giới hạn `30` thư/phút, cửa sổ `10s`, chế độ `450`).
2. Mở **Client**:
   - Tab **Cấu hình SMTP**: chọn `Local Mock Server (localhost:2525)` → **Kiểm tra kết nối**.
   - Tab **Chiến dịch**: nhập `sample/recipients.csv` hoặc **Tạo dữ liệu thử** (100 người nhận, có địa chỉ `bounce` để minh họa lỗi `550`).
   - Tab **Gửi & Giám sát**: đặt **RPM tối đa = 120** (cao hơn ngưỡng server) → **Bắt đầu gửi**.
3. Quan sát:
   - Server trả `450`/`421` khi vượt ngưỡng.
   - Client chuyển sang **Backoff**, giảm RPM một nửa, đưa thư vào **Retry Queue**, sau đó phục hồi dần (**Additive Increase**) – biểu đồ có dạng răng cưa đặc trưng của AIMD.
   - Kết thúc: **Xuất báo cáo CSV**, mở thư mục `mailbox/` để xem các file `.eml`.

## 8. Tiến độ thực hiện

| Milestone | Thời gian | Nội dung | Trạng thái |
| :--- | :--- | :--- | :--- |
| Tuần 1 | 07/12 – 13/12 | Nghiên cứu SMTP, thiết kế kiến trúc & thuật toán | ✅ Hoàn thành |
| Tuần 2 | 14/12 – 20/12 | SMTP Client, MIME, Model, Mock SMTP Server | ✅ Hoàn thành |
| Tuần 3 | 21/12 – 27/12 | Hàng đợi, Token Bucket, Congestion Control, MailEngine | ✅ Hoàn thành |
| Tuần 4 | 28/12 – 03/01 | Giao diện Client/Server, biểu đồ, Import/Export | ✅ Hoàn thành sớm |
| Tuần 5 | 04/01 – 08/01 | Main, Stress Test, tối ưu & hoàn thiện báo cáo | ⏳ Đang thực hiện |

## 9. Bảng thống kê đóng góp thành viên

| MSSV | Họ và Tên | Công việc đã thực hiện | Merge Requests |
| :--- | :--- | :--- | :--- |
| 2380600497 | Trương Nhật Đăng *(Nhóm trưởng)* | Khởi tạo repo & quy trình; SMTP Client (TCP/TLS/AUTH); MIME, Model, Import/Export CSV-XLSX; Hàng đợi, Token Bucket, Congestion Control, MailEngine; dọn dẹp mã nguồn | !2, !7, !8, !16 |
| 2380601449 | Nguyễn Trọng Nghĩa | Mock SMTP Server (Rate Limit `421/450/451`, lưu `.eml`, log); giao diện `ServerGUI` | !12, !13 |
| 2380602551 | Hồ Thái Vinh | Biểu đồ `RateChartPanel`, bảng `JobTableModel`, giao diện `ClientGUI` | !11, !14 |
| 2380614694 | Nguyễn Kim Trung Nguyên | *(cập nhật khi có Merge Request)* | – |
| 2380601907 | Trần Thọ Sáng | *(cập nhật khi có Merge Request)* | – |

## 10. Quy trình làm việc nhóm

- Mỗi đầu việc tạo **Issue** (1 người phụ trách, có Label và Milestone) trước khi code.
- Nhánh `main` được bảo vệ; mỗi Issue làm trên nhánh `feature/<MSSV>-issue-<số>-<tên-ngắn>`.
- Commit theo **Conventional Commits**: `feat:`, `fix:`, `refactor:`, `docs:`.
- Gộp code qua **Pull Request** có mô tả chi tiết và ảnh chụp màn hình.
