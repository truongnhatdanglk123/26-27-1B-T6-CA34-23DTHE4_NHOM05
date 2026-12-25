package massmailer.model;

/** Trạng thái của một email trong hàng đợi. */
public enum JobStatus {
    PENDING("Chờ gửi"),
    SENDING("Đang gửi"),
    SUCCESS("Thành công"),
    DEFERRED("Tạm hoãn"),
    FAILED("Thất bại");

    private final String label;

    JobStatus(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    @Override
    public String toString() {
        return label;
    }
}
