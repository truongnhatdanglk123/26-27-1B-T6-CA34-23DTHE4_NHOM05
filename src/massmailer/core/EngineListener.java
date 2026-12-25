package massmailer.core;

import massmailer.model.EmailJob;

/** Nhận sự kiện từ {@link MailEngine} (được gọi từ các luồng gửi, KHÔNG phải luồng giao diện). */
public interface EngineListener {

    default void onJobUpdated(EmailJob job) {
    }

    default void onLog(String message) {
    }

    default void onFinished(String summary) {
    }
}
