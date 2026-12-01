package com.secureerp.agent.conversation;

import com.secureerp.agent.identity.SessionIdentity;
import com.secureerp.agent.platform.ConversationId;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * The conversation module's API for its web adapter (UC-01, DATA_FLOW §1). Every call takes the session
 * identity, never a customer value from the request (ARCH-08b); failures are {@code ApplicationException}
 * codes (404 for someone else's or a missing conversation, 403, 409 while another turn of the
 * conversation is running, 429).
 */
public interface Chat {

    ConversationId create(SessionIdentity identity);

    ChatTurn post(SessionIdentity identity, ConversationId conversation, UUID clientEventId, String text);

    List<ChatMessage> messages(SessionIdentity identity, ConversationId conversation);

    /** Who answers the conversation now, as the owning customer may see it (UX13-CONV-STATE, A-62). */
    CustomerState state(SessionIdentity identity, ConversationId conversation);

    /**
     * A stored customer, bot or staff message as the owner (or the staff member holding the conversation) sees it:
     * sanitized or validated text only. {@code sentAt} is when the message was stored, in UTC and truncated to
     * whole seconds (UX13-MSG-TIME, A-61); the display time zone is the client's concern. No message ID.
     * {@code kind} tells a fixed backend sentence ({@code SYSTEM}) from any other text (A-93).
     */
    record ChatMessage(String direction, MessageKind kind, String text, Instant sentAt) {
    }

    /**
     * CHAT-SYSTEM-TEXT (A-93): {@code SYSTEM} is one of the backend's fixed sentences (handed off, waiting for staff,
     * with staff, VIN prompt), set by the server when it stores the bot row, never derived from the text. Everything
     * else, every model answer included, is {@code TEXT}. Never a reason (A-14).
     */
    enum MessageKind {
        TEXT,
        SYSTEM
    }

    /**
     * The customer-visible state of a conversation (A-62): {@code BOT} the assistant answers,
     * {@code WAITING_STAFF} handed off and waiting for a staff member, {@code STAFF} a staff member took it.
     * Never the handoff reason (A-14), the team or the staff member.
     */
    enum CustomerState {
        BOT,
        WAITING_STAFF,
        STAFF
    }
}
