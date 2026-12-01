package com.secureerp.agent.conversation;

import static org.assertj.core.api.Assertions.assertThat;

import com.secureerp.agent.DemoHttpClient;
import java.net.http.HttpResponse;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * OUTPUT-ORDER-CLAIM-CROSS-TURN (A-97, owner 2026-12-01 1A–4A) over HTTP with PostgreSQL. A quote issued in one turn
 * makes the next turns of the conversation check the model's answer with the stricter order-claim rule (A-90), though
 * the customer's next message names no order ("ok em"). Neither customer message has an order word, so only the
 * conversation's record of the quote (V22) can turn the rule on; a conversation without a quote is the control.
 */
class OrderClaimCrossTurnIT extends ChatEnvironment {

    private static final String OE = "04465-0K290";
    private static final Pattern HANDOFF_ID = Pattern.compile("\"handoffId\":(\\d+)");
    /** Blocked only in an order context (OutputValidatorOrderClaimContextTest). */
    private static final String DONE_CLAIM = "Dạ duyệt rồi";

    private Object quoteIssuedAt(String conversation) {
        return jdbc.queryForObject("select quote_issued_at from conversation where conversation_id = ?", Object.class,
                conversation);
    }

    @Test
    void aDoneClaimAfterAQuoteFromAnEarlierTurnIsHandedOff() {
        DemoHttpClient client = loggedIn("cust-a");
        String conversation = createConversation(client);
        script(toolCall("searchVerifiedProduct", "{\"oe\":\"" + OE + "\"}"), quoteFirstCandidate(2),
                text("Dạ, em gửi anh thông tin bên dưới."), text(DONE_CLAIM));

        HttpResponse<String> quoted = send(client, conversation, "Cần 2 bộ má phanh " + OE);
        assertThat(quoted.statusCode()).as(quoted.body()).isEqualTo(200);
        assertThat(quoted.body()).contains("\"handedOff\":false").contains("\"quoteRef\":\"");
        assertThat(quoteIssuedAt(conversation)).isNotNull();

        HttpResponse<String> next = send(client, conversation, "ok em");
        assertThat(next.statusCode()).as(next.body()).isEqualTo(200);
        assertThat(next.body()).contains("\"handedOff\":true").doesNotContain(DONE_CLAIM);
        assertThat(handoffReason(conversation)).isEqualTo("OUTPUT_REJECTED");
        assertThat(providerBodies()).hasSize(4);
        // The record is server state only: no provider body names it.
        assertThat(providerBodies()).noneMatch(body -> body.contains("quoteIssued") || body.contains("quote_issued"));
        assertNothingRestrictedLeftTheApplication();
    }

    /** Control: the same two messages without a quote; the A-83 rules let the same answer through (a known gap). */
    @Test
    void withoutAnEarlierQuoteTheSameAnswerPasses() {
        DemoHttpClient client = loggedIn("cust-a");
        String conversation = createConversation(client);
        script(text("Dạ, anh cho em biết đời xe nhé."), text(DONE_CLAIM));

        assertThat(send(client, conversation, "Cần 2 bộ má phanh " + OE).body()).contains("\"handedOff\":false");
        assertThat(quoteIssuedAt(conversation)).isNull();

        HttpResponse<String> next = send(client, conversation, "ok em");
        assertThat(next.statusCode()).as(next.body()).isEqualTo(200);
        assertThat(next.body()).contains("\"reply\":\"" + DONE_CLAIM + "\"").contains("\"handedOff\":false");
        assertThat(handoffs(conversation)).isZero();
    }

    /**
     * A-97 review M-1 (security, QA): the quote is issued, the model's answer is rejected and the turn handed off. The
     * conversation still records the quote, so after staff resolve the handoff, "ok em" with a done claim is handed off.
     */
    @Test
    void aQuoteIssuedInAHandedOffTurnStillCounts() {
        DemoHttpClient client = loggedIn("cust-a");
        String conversation = createConversation(client);
        script(toolCall("searchVerifiedProduct", "{\"oe\":\"" + OE + "\"}"), quoteFirstCandidate(2), text(DONE_CLAIM),
                text(DONE_CLAIM));

        HttpResponse<String> quoted = send(client, conversation, "Cần 2 bộ má phanh " + OE);
        assertThat(quoted.body()).contains("\"handedOff\":true").contains("\"quoteCard\":null");
        assertThat(handoffReason(conversation)).isEqualTo("OUTPUT_REJECTED");
        assertThat(quoteIssuedAt(conversation)).isNotNull();

        DemoHttpClient sales = loggedIn("sales-1");
        Matcher matcher = HANDOFF_ID.matcher(sales.get("/api/internal/handoffs").body());
        assertThat(matcher.find()).isTrue();
        assertThat(sales.postEmpty("/api/internal/handoffs/" + matcher.group(1) + "/claim").statusCode()).isEqualTo(200);
        assertThat(sales.postEmpty("/api/internal/handoffs/" + matcher.group(1) + "/resolve").statusCode())
                .isEqualTo(200);

        HttpResponse<String> next = send(client, conversation, "ok em");
        assertThat(next.statusCode()).as(next.body()).isEqualTo(200);
        assertThat(next.body()).contains("\"handedOff\":true").doesNotContain(DONE_CLAIM);
        assertThat(jdbc.queryForList("select reason_code from handoff where conversation_id = ? order by handoff_id",
                String.class, conversation)).containsExactly("OUTPUT_REJECTED", "OUTPUT_REJECTED");
    }

    /** The record belongs to the conversation: another conversation of the same customer stays on the A-83 rules. */
    @Test
    void aQuoteInOneConversationDoesNotChangeAnother() {
        DemoHttpClient client = loggedIn("cust-a");
        String quotedConversation = createConversation(client);
        String other = createConversation(client);
        script(toolCall("searchVerifiedProduct", "{\"oe\":\"" + OE + "\"}"), quoteFirstCandidate(2),
                text("Dạ, em gửi anh thông tin bên dưới."), text(DONE_CLAIM));

        assertThat(send(client, quotedConversation, "Cần 2 bộ má phanh " + OE).body()).contains("\"quoteRef\":\"");
        HttpResponse<String> next = send(client, other, "ok em");

        assertThat(next.body()).contains("\"reply\":\"" + DONE_CLAIM + "\"").contains("\"handedOff\":false");
        assertThat(quoteIssuedAt(other)).isNull();
        assertThat(quoteIssuedAt(quotedConversation)).isNotNull();
    }
}
