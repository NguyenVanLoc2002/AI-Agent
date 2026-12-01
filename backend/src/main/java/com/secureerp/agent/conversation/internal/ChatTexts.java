package com.secureerp.agent.conversation.internal;

/**
 * Fixed customer-facing texts for turns without a model answer. They never say why (A-14: no reason to
 * the customer; reasons are internal codes for staff).
 */
final class ChatTexts {

    static final String HANDED_OFF =
            "Yêu cầu của bạn đã được chuyển cho nhân viên tư vấn. Nhân viên sẽ phản hồi bạn sớm.";
    static final String WAITING_FOR_STAFF =
            "Cuộc trò chuyện đang chờ nhân viên tư vấn. Nhân viên sẽ phản hồi bạn sớm.";
    /** EP-08a: a staff member holds the conversation; the customer's message is stored for them. */
    static final String WITH_STAFF = "Nhân viên tư vấn đã nhận được tin nhắn của bạn.";
    static final String VIN_AGAIN =
            "Số VIN chưa hợp lệ hoặc có nhiều hơn một số VIN. Vui lòng gửi lại đúng một số VIN gồm 17 ký tự.";
    static final String BLOCKED_PLACEHOLDER = "[tin nhắn đã bị chặn]";

    private ChatTexts() {
    }

    /**
     * CHAT-SYSTEM-TEXT (A-93, security review L-1): the only texts that may be stored as a SYSTEM bot message. A
     * notice takes one of these, never a {@code String}, so no model, tool, customer or staff text can become one
     * by a later change without a compile error.
     */
    enum Notice {
        HANDED_OFF(ChatTexts.HANDED_OFF),
        WAITING_FOR_STAFF(ChatTexts.WAITING_FOR_STAFF),
        WITH_STAFF(ChatTexts.WITH_STAFF),
        VIN_AGAIN(ChatTexts.VIN_AGAIN);

        private final String text;

        Notice(String text) {
            this.text = text;
        }

        String text() {
            return text;
        }
    }
}
