package com.secureerp.agent.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.secureerp.agent.DemoHttpClient;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * CHAT-SYSTEM-TEXT (A-93, owner 2026-12-01 1A–5A) over HTTP with PostgreSQL: a fixed backend sentence is a bot
 * message of kind {@code SYSTEM} in the turn answer, in a replay and in the customer and staff reads; a model
 * answer is {@code TEXT} even when it copies a fixed sentence word for word. The kind is stored by the server (V21)
 * and the database refuses {@code SYSTEM} on any row that is not a bot row.
 *
 * <p>Demo configuration: cust-a is served by team-1 (sales-1).
 */
class ChatSystemTextIT extends ChatEnvironment {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern HANDOFF_ID = Pattern.compile("\"handoffId\":(\\d+)");
    /** ChatTexts.HANDED_OFF and ChatTexts.WAITING_FOR_STAFF (package-private in conversation.internal). */
    private static final String HANDED_OFF =
            "Yêu cầu của bạn đã được chuyển cho nhân viên tư vấn. Nhân viên sẽ phản hồi bạn sớm.";
    private static final String WAITING_FOR_STAFF =
            "Cuộc trò chuyện đang chờ nhân viên tư vấn. Nhân viên sẽ phản hồi bạn sớm.";
    private static final String WITH_STAFF = "Nhân viên tư vấn đã nhận được tin nhắn của bạn.";

    private static JsonNode json(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return JSON.readTree(response.body());
    }

    /** "direction/kind/text" per message, oldest first. */
    private static List<String> rows(HttpResponse<String> response) {
        List<String> rows = new ArrayList<>();
        json(response).forEach(m -> rows.add(m.get("direction").asText() + "/" + m.get("kind").asText() + "/"
                + m.get("text").asText()));
        return rows;
    }

    @Test
    void aModelAnswerIsTextAndEveryFixedSentenceIsSystem() {
        DemoHttpClient customer = loggedIn("cust-a");
        String conversation = createConversation(customer);
        script(text("Chào bạn, bạn cần phụ tùng gì?"));
        JsonNode answer = json(send(customer, conversation, "Xin chào"));
        assertThat(answer.get("replyKind").asText()).isEqualTo("TEXT");
        assertThat(answer.get("handedOff").asBoolean()).isFalse();

        providerStatus(500);
        UUID handoffEvent = UUID.randomUUID();
        JsonNode handedOff = json(send(customer, conversation, handoffEvent, "Tôi cần tư vấn má phanh"));
        assertThat(handedOff.get("replyKind").asText()).isEqualTo("SYSTEM");
        assertThat(handedOff.get("reply").asText()).isEqualTo(HANDED_OFF);
        JsonNode waiting = json(send(customer, conversation, "Còn ai không?"));
        assertThat(waiting.get("replyKind").asText()).isEqualTo("SYSTEM");
        assertThat(waiting.get("reply").asText()).isEqualTo(WAITING_FOR_STAFF);

        // A replay answers with the stored kind (no new row).
        JsonNode replay = json(send(customer, conversation, handoffEvent, "Tôi cần tư vấn má phanh"));
        assertThat(replay.get("duplicate").asBoolean()).isTrue();
        assertThat(replay.get("replyKind").asText()).isEqualTo("SYSTEM");

        List<String> expected = List.of("CUSTOMER/TEXT/Xin chào", "BOT/TEXT/Chào bạn, bạn cần phụ tùng gì?",
                "CUSTOMER/TEXT/Tôi cần tư vấn má phanh", "BOT/SYSTEM/" + HANDED_OFF,
                "CUSTOMER/TEXT/Còn ai không?", "BOT/SYSTEM/" + WAITING_FOR_STAFF);
        assertThat(rows(customer.get("/api/demo/conversations/" + conversation + "/messages")))
                .containsExactlyElementsOf(expected);

        // The staff member holding the conversation reads the same kinds; a staff message is TEXT.
        DemoHttpClient sales = loggedIn("sales-1");
        Matcher matcher = HANDOFF_ID.matcher(sales.get("/api/internal/handoffs").body());
        assertThat(matcher.find()).isTrue();
        assertThat(sales.postEmpty("/api/internal/handoffs/" + matcher.group(1) + "/claim").statusCode())
                .isEqualTo(200);
        assertThat(sales.postJson("/api/internal/conversations/" + conversation + "/messages",
                "{\"clientEventId\":\"" + UUID.randomUUID() + "\",\"text\":\"" + WITH_STAFF + "\"}").statusCode())
                .isEqualTo(204);
        JsonNode withStaff = json(send(customer, conversation, "Cảm ơn em"));
        assertThat(withStaff.get("replyKind").asText()).isEqualTo("SYSTEM");
        assertThat(withStaff.get("reply").asText()).isEqualTo(WITH_STAFF);

        List<String> afterStaff = new ArrayList<>(expected);
        afterStaff.addAll(List.of("STAFF/TEXT/" + WITH_STAFF, "CUSTOMER/TEXT/Cảm ơn em", "BOT/SYSTEM/" + WITH_STAFF));
        assertThat(rows(sales.get("/api/internal/conversations/" + conversation + "/messages")))
                .containsExactlyElementsOf(afterStaff);
        assertThat(rows(customer.get("/api/demo/conversations/" + conversation + "/messages")))
                .containsExactlyElementsOf(afterStaff);
    }

    /** The model cannot pose as the backend: its copy of a fixed sentence stays TEXT and hands nothing off. */
    @Test
    void aModelAnswerCopyingAFixedSentenceStaysText() {
        DemoHttpClient customer = loggedIn("cust-a");
        String conversation = createConversation(customer);
        script(text(HANDED_OFF));

        JsonNode answer = json(send(customer, conversation, "Xin chào"));

        assertThat(answer.get("reply").asText()).isEqualTo(HANDED_OFF);
        assertThat(answer.get("replyKind").asText()).isEqualTo("TEXT");
        assertThat(answer.get("handedOff").asBoolean()).isFalse();
        assertThat(rows(customer.get("/api/demo/conversations/" + conversation + "/messages")))
                .containsExactly("CUSTOMER/TEXT/Xin chào", "BOT/TEXT/" + HANDED_OFF);
        assertThat(handoffs(conversation)).isZero();
    }

    /** V21: SYSTEM only on bot rows, and no other kind than TEXT and SYSTEM. */
    @Test
    void theDatabaseRefusesSystemOutsideBotRowsAndUnknownKinds() {
        DemoHttpClient customer = loggedIn("cust-a");
        String conversation = createConversation(customer);
        String insert = "insert into message (conversation_id, turn_id, direction, client_event_id, kind, text, "
                + "created_at) values (?, ?, ?, ?, ?, 'x', now())";

        assertThatThrownBy(() -> jdbc.update(insert, conversation, UUID.randomUUID(), "CUSTOMER", UUID.randomUUID(),
                "SYSTEM")).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(insert, conversation, UUID.randomUUID(), "STAFF", UUID.randomUUID(),
                "SYSTEM")).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(insert, conversation, UUID.randomUUID(), "BOT", null, "NOTICE"))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbc.update(insert, conversation, UUID.randomUUID(), "BOT", null, "SYSTEM")).isEqualTo(1);
        // A row written without a kind (code before V21) is TEXT.
        jdbc.update("insert into message (conversation_id, turn_id, direction, text, created_at) "
                + "values (?, ?, 'BOT', 'y', now())", conversation, UUID.randomUUID());
        assertThat(jdbc.queryForObject("select kind from message where conversation_id = ? and text = 'y'",
                String.class, conversation)).isEqualTo("TEXT");
    }

    /**
     * V21's update of rows stored before it, run again on rows written the old way (kind TEXT): each fixed sentence
     * with the flag it was stored with becomes SYSTEM; a handed-off row with any other text, a model answer (never
     * handed off) that copied a handoff sentence, and a customer row stay TEXT (security review L-2).
     */
    @Test
    void theBackfillMarksOnlyTheFixedSentencesOfOlderRows() throws IOException {
        DemoHttpClient customer = loggedIn("cust-a");
        String conversation = createConversation(customer);
        String vinAgain = "Số VIN chưa hợp lệ hoặc có nhiều hơn một số VIN. Vui lòng gửi lại đúng một số VIN gồm 17 ký tự.";
        String bot = "insert into message (conversation_id, turn_id, direction, text, handed_off, created_at) "
                + "values (?, ?, 'BOT', ?, ?, ?)";
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update(bot, conversation, UUID.randomUUID(), HANDED_OFF, true, now);
        jdbc.update(bot, conversation, UUID.randomUUID(), WAITING_FOR_STAFF, true, now);
        jdbc.update(bot, conversation, UUID.randomUUID(), WITH_STAFF, true, now);
        jdbc.update(bot, conversation, UUID.randomUUID(), vinAgain, false, now);
        jdbc.update(bot, conversation, UUID.randomUUID(), "Câu trả lời của mô hình", false, now);
        jdbc.update(bot, conversation, UUID.randomUUID(), "Một câu khác khi chuyển nhân viên", true, now);
        jdbc.update(bot, conversation, UUID.randomUUID(), HANDED_OFF, false, now);
        jdbc.update(bot, conversation, UUID.randomUUID(), vinAgain, true, now);
        jdbc.update("insert into message (conversation_id, turn_id, direction, client_event_id, text, created_at) "
                + "values (?, ?, 'CUSTOMER', ?, ?, now())", conversation, UUID.randomUUID(), UUID.randomUUID(), vinAgain);

        jdbc.update(backfillStatement());

        assertThat(jdbc.queryForList("select direction || '/' || kind || '/' || text from message "
                + "where conversation_id = ? order by message_id", String.class, conversation))
                .containsExactly("BOT/SYSTEM/" + HANDED_OFF, "BOT/SYSTEM/" + WAITING_FOR_STAFF, "BOT/SYSTEM/" + WITH_STAFF,
                        "BOT/SYSTEM/" + vinAgain, "BOT/TEXT/Câu trả lời của mô hình",
                        "BOT/TEXT/Một câu khác khi chuyển nhân viên", "BOT/TEXT/" + HANDED_OFF, "BOT/TEXT/" + vinAgain,
                        "CUSTOMER/TEXT/" + vinAgain);
    }

    /** The {@code update} statement of V21, as shipped. */
    private static String backfillStatement() throws IOException {
        String migration = Files.readString(Path.of("src/main/resources/db/migration/V21__message_kind.sql"),
                StandardCharsets.UTF_8);
        int start = migration.indexOf("update message set kind");
        assertThat(start).isPositive();
        return migration.substring(start, migration.indexOf(';', start));
    }
}
