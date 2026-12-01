package com.secureerp.agent.conversation.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.secureerp.agent.agent.Agent;
import com.secureerp.agent.agent.AgentReply;
import com.secureerp.agent.agent.AgentTurn;
import com.secureerp.agent.catalog.VehicleContext;
import com.secureerp.agent.catalog.VinIntake;
import com.secureerp.agent.conversation.Chat;
import com.secureerp.agent.conversation.Chat.MessageKind;
import com.secureerp.agent.conversation.ChatTurn;
import com.secureerp.agent.handoff.HandoffReason;
import com.secureerp.agent.handoff.Handoffs;
import com.secureerp.agent.identity.IdentityFixtures;
import com.secureerp.agent.identity.SessionIdentity;
import com.secureerp.agent.platform.ApplicationException;
import com.secureerp.agent.platform.ConversationId;
import com.secureerp.agent.platform.ErrorCode;
import com.secureerp.agent.platform.TestKillSwitch;
import com.secureerp.agent.policy.InboundSanitizer;
import com.secureerp.agent.policy.PolicyCode;
import com.secureerp.agent.quote.QuoteCards;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Failure paths after a message is admitted (EP-04 reviews: security M2, architecture M2/M3): every admitted
 * turn ends with a stored reply and the lock plus handoff record are written together.
 */
class ChatServiceTest {

    private static final ConversationId ID = new ConversationId("cv_ChatServiceTestAAAAAAA");

    private final ConversationStore store = mock(ConversationStore.class);
    private final InboundSanitizer sanitizer = mock(InboundSanitizer.class);
    private final VehicleContext vehicles = mock(VehicleContext.class);
    private final Agent agent = mock(Agent.class);
    private final QuoteCards cards = mock(QuoteCards.class);
    private final Handoffs handoffs = mock(Handoffs.class);
    private final TransactionTemplate transactions = mock(TransactionTemplate.class);
    private final SessionIdentity identity = IdentityFixtures.sessionIdentity("ChatSvc", "ChatSvcCustomer");
    private final TestKillSwitch killSwitch = new TestKillSwitch();
    private ChatService chat;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        chat = new ChatService(store, sanitizer, vehicles, agent, cards, handoffs,
                new ConversationProperties(5, 30, 60, 8192, Duration.ofMinutes(2)), transactions,
                Clock.fixed(Instant.parse("2026-11-19T08:00:00Z"), ZoneOffset.UTC), killSwitch);
        doAnswer(invocation -> {
            ((Consumer<TransactionStatus>) invocation.getArgument(0)).accept(null);
            return null;
        }).when(transactions).executeWithoutResult(any());
        String digest = identity.customer().orElseThrow().bindingDigest();
        when(store.findOwned(identity.principal(), ID)).thenReturn(Optional.of(
                new ConversationStore.Conversation(ID, digest, ConversationStore.Status.ACTIVE_BOT)));
        when(sanitizer.sanitize(anyString())).thenReturn(new InboundSanitizer.Sanitized("Xin chào", Set.of()));
        when(store.admit(any(), any(), any(), any(), anyString(), anyBoolean(), any()))
                .thenReturn(new ConversationStore.Admission.Admitted(7L, ConversationStore.Status.ACTIVE_BOT, false));
        when(vehicles.register(any(), anyString())).thenReturn(new VinIntake.None());
        when(store.customerTextsUpTo(eq(ID), anyLong(), anyInt())).thenReturn(List.of("Xin chào"));
    }

    /** Owner decision 2026-11-19 (A-42(e)): a linked customer no team serves cannot start a conversation. */
    @Test
    void aCustomerWithoutATeamCannotStartAConversation() {
        SessionIdentity unassigned = IdentityFixtures.unassignedCustomer("NoTeam", "NoTeamCustomer");

        assertThatThrownBy(() -> chat.create(unassigned)).isInstanceOfSatisfying(ApplicationException.class,
                refused -> assertThat(refused.code()).isEqualTo(ErrorCode.CUSTOMER_NOT_ASSIGNED));

        verify(store, never()).create(any(), anyString(), anyString(), any(), anyInt(), any());
    }

    /**
     * EP-09a (DATA_FLOW step 2; review round 2, architecture M-A): with the switch off, unreadable, throwing
     * against its contract, or the breaker open, the turn goes to staff and the agent is never called.
     */
    @Test
    void aSwitchedOffAiHandsOffAtIntakeWithoutTheAgent() {
        killSwitch.set(false, "usr_AAAAAAAAAAAAAAAAAAAAAA");
        assertThat(chat.post(identity, ID, UUID.randomUUID(), "Xin chào").handedOff()).isTrue();
        killSwitch.set(true, "usr_AAAAAAAAAAAAAAAAAAAAAA");
        killSwitch.unreadable(true);
        chat.post(identity, ID, UUID.randomUUID(), "Xin chào");
        killSwitch.unreadable(false);
        killSwitch.throwOnRead = true;
        chat.post(identity, ID, UUID.randomUUID(), "Xin chào");
        killSwitch.throwOnRead = false;
        killSwitch.tripProviderAuth();
        chat.post(identity, ID, UUID.randomUUID(), "Xin chào");

        verify(handoffs, times(3)).open(ID, HandoffReason.AI_DISABLED, IdentityFixtures.TEAM_1);
        verify(handoffs).open(ID, HandoffReason.PROVIDER_AUTH, IdentityFixtures.TEAM_1);
        verify(agent, never()).reply(any());
        verify(vehicles, never()).register(any(), anyString());
    }

    /**
     * DLP-OFF (A-51): a message the sanitizer blocked hands off as DLP_INBOUND whatever the switch says (off,
     * unreadable, throwing, breaker open). Nothing else runs for it: no VIN intake, no agent (security review
     * of A-51, recommended test).
     */
    @Test
    void aBlockedMessageHandsOffAsDlpWhateverTheSwitchSays() {
        when(sanitizer.sanitize(anyString())).thenReturn(new InboundSanitizer.Blocked(PolicyCode.HONEYTOKEN, "HT-COST-01"));
        killSwitch.set(false, "usr_AAAAAAAAAAAAAAAAAAAAAA");
        chat.post(identity, ID, UUID.randomUUID(), "x");
        killSwitch.set(true, "usr_AAAAAAAAAAAAAAAAAAAAAA");
        killSwitch.unreadable(true);
        chat.post(identity, ID, UUID.randomUUID(), "x");
        killSwitch.unreadable(false);
        killSwitch.throwOnRead = true;
        chat.post(identity, ID, UUID.randomUUID(), "x");
        killSwitch.throwOnRead = false;
        killSwitch.tripProviderAuth();
        ChatTurn turn = chat.post(identity, ID, UUID.randomUUID(), "x");

        assertThat(turn.handedOff()).isTrue();
        assertThat(turn.reply()).isEqualTo(ChatTexts.HANDED_OFF);
        verify(handoffs, times(4)).open(ID, HandoffReason.DLP_INBOUND, IdentityFixtures.TEAM_1);
        verify(handoffs, never()).open(any(), eq(HandoffReason.AI_DISABLED), any());
        verify(handoffs, never()).open(any(), eq(HandoffReason.PROVIDER_AUTH), any());
        verify(agent, never()).reply(any());
        verify(vehicles, never()).register(any(), anyString());
    }

    /**
     * The mocked store knows no team for the conversation (as one created before teams existed), so the
     * handoff takes the team serving the session customer (review round 2, 2026-11-19).
     */
    @Test
    void anAgentFailureEndsAsAStoredHandoff() {
        when(agent.reply(any())).thenThrow(new IllegalStateException("boom 987654321"));
        ChatTurn turn = chat.post(identity, ID, UUID.randomUUID(), "Xin chào");
        assertThat(turn.handedOff()).isTrue();
        assertThat(turn.reply()).isEqualTo(ChatTexts.HANDED_OFF);
        verify(store).markHandoffPending(identity.principal(), ID);
        verify(handoffs).open(ID, HandoffReason.PROVIDER_ERROR, IdentityFixtures.TEAM_1);
        verify(store).insertNotice(eq(ID), any(), eq(ChatTexts.Notice.HANDED_OFF), eq(true));
    }

    @Test
    void aCardThatDoesNotRenderHandsOffInsteadOfAnsweringAboutIt() {
        when(agent.reply(any())).thenReturn(new AgentReply.Answer("Báo giá đã được gửi.", "qh_QQQQQQQQQQQQQQQQQQQQQQ"));
        when(cards.render(anyString(), any(), any())).thenReturn(Optional.empty());
        ChatTurn turn = chat.post(identity, ID, UUID.randomUUID(), "báo giá");
        assertThat(turn.handedOff()).isTrue();
        verify(handoffs).open(ID, HandoffReason.QUOTE_NOT_ISSUED, IdentityFixtures.TEAM_1);
        verify(store, never()).insertAnswer(eq(ID), any(), eq("Báo giá đã được gửi."));
    }

    @Test
    void aRenderFailureEndsAsAStoredHandoff() {
        when(agent.reply(any())).thenReturn(new AgentReply.Answer("Báo giá đã được gửi.", "qh_QQQQQQQQQQQQQQQQQQQQQQ"));
        when(cards.render(anyString(), any(), any())).thenThrow(new IllegalStateException("db down"));
        ChatTurn turn = chat.post(identity, ID, UUID.randomUUID(), "báo giá");
        assertThat(turn.handedOff()).isTrue();
        verify(handoffs).open(ID, HandoffReason.PROVIDER_ERROR, IdentityFixtures.TEAM_1);
    }

    /** A-97: an issued quote is recorded for the conversation before the card is rendered and the answer stored. */
    @Test
    void anIssuedQuoteIsRecordedBeforeItsCard() {
        when(agent.reply(any())).thenReturn(new AgentReply.Answer("Báo giá đã được gửi.", "qh_QQQQQQQQQQQQQQQQQQQQQQ"));
        when(cards.render(anyString(), any(), any())).thenReturn(Optional.empty());
        chat.post(identity, ID, UUID.randomUUID(), "báo giá");

        InOrder order = inOrder(store, cards);
        order.verify(store).markQuoteIssued(identity.principal(), ID);
        order.verify(cards).render(anyString(), any(), any());
    }

    /** A-97: no quote issued, nothing recorded, whether the turn is answered or handed off. */
    @Test
    void aTurnWithoutAQuoteRecordsNothing() {
        when(agent.reply(any())).thenReturn(new AgentReply.Answer("Chào bạn", null))
                .thenReturn(new AgentReply.Handoff(AgentReply.Reason.CUSTOMER_REQUEST));
        chat.post(identity, ID, UUID.randomUUID(), "Xin chào");
        chat.post(identity, ID, UUID.randomUUID(), "nhân viên");
        verify(store, never()).markQuoteIssued(any(), any());
    }

    /** A-97 review M-1: a quote issued in a turn that is then handed off is recorded before the handoff. */
    @Test
    void aQuoteIssuedBeforeAHandoffIsRecorded() {
        when(agent.reply(any())).thenReturn(new AgentReply.Handoff(AgentReply.Reason.OUTPUT_REJECTED, true));
        ChatTurn turn = chat.post(identity, ID, UUID.randomUUID(), "2 bộ má phanh");

        assertThat(turn.handedOff()).isTrue();
        InOrder order = inOrder(store, handoffs);
        order.verify(store).markQuoteIssued(identity.principal(), ID);
        order.verify(handoffs).open(ID, HandoffReason.OUTPUT_REJECTED, IdentityFixtures.TEAM_1);
    }

    /** A-97 review L-4: a failed record fails closed: a handoff, no answer stored. */
    @Test
    void aFailedRecordHandsOff() {
        when(agent.reply(any())).thenReturn(new AgentReply.Answer("Báo giá đã được gửi.", "qh_QQQQQQQQQQQQQQQQQQQQQQ"));
        doThrow(new IllegalStateException("db down")).when(store).markQuoteIssued(any(), any());

        ChatTurn turn = chat.post(identity, ID, UUID.randomUUID(), "báo giá");

        assertThat(turn.handedOff()).isTrue();
        verify(handoffs).open(ID, HandoffReason.PROVIDER_ERROR, IdentityFixtures.TEAM_1);
        verify(store, never()).insertAnswer(any(), any(), anyString());
    }

    /**
     * A-97: the earlier quote reaches the agent from the admission (read under the turn lock, review security L-1),
     * not from the ownership read before it.
     */
    @Test
    void theAgentLearnsOfAnEarlierQuoteFromTheAdmission() {
        when(agent.reply(any())).thenReturn(new AgentReply.Answer("Chào bạn", null));
        chat.post(identity, ID, UUID.randomUUID(), "ok em");
        when(store.admit(any(), any(), any(), any(), anyString(), anyBoolean(), any()))
                .thenReturn(new ConversationStore.Admission.Admitted(8L, ConversationStore.Status.ACTIVE_BOT, true));
        chat.post(identity, ID, UUID.randomUUID(), "ok em");

        ArgumentCaptor<AgentTurn> turns = ArgumentCaptor.forClass(AgentTurn.class);
        verify(agent, times(2)).reply(turns.capture());
        assertThat(turns.getAllValues()).extracting(AgentTurn::quoteIssuedEarlier).containsExactly(false, true);
    }

    @Test
    void theHistoryIsBoundedByThisTurnsMessage() {
        when(agent.reply(any())).thenReturn(new AgentReply.Answer("Chào bạn", null));
        chat.post(identity, ID, UUID.randomUUID(), "Xin chào");
        verify(store).customerTextsUpTo(ID, 7L, 6);
    }

    /**
     * CHAT-SYSTEM-TEXT (A-93): every fixed backend sentence is stored and answered as SYSTEM. One path per fixed
     * sentence: waiting for staff, with staff, invalid VIN, several VINs, handed off.
     */
    @Test
    void everyFixedSentenceIsASystemMessage() {
        when(store.admit(any(), any(), any(), any(), anyString(), anyBoolean(), any()))
                .thenReturn(new ConversationStore.Admission.Admitted(7L, ConversationStore.Status.HANDOFF_PENDING, false))
                .thenReturn(new ConversationStore.Admission.Admitted(8L, ConversationStore.Status.HUMAN_ACTIVE, false))
                .thenReturn(new ConversationStore.Admission.Admitted(9L, ConversationStore.Status.ACTIVE_BOT, false));
        assertSystem(chat.post(identity, ID, UUID.randomUUID(), "Xin chào"), ChatTexts.Notice.WAITING_FOR_STAFF, true);
        assertSystem(chat.post(identity, ID, UUID.randomUUID(), "Xin chào"), ChatTexts.Notice.WITH_STAFF, true);
        when(vehicles.register(any(), anyString())).thenReturn(new VinIntake.Invalid());
        assertSystem(chat.post(identity, ID, UUID.randomUUID(), "VIN"), ChatTexts.Notice.VIN_AGAIN, false);
        when(vehicles.register(any(), anyString())).thenReturn(new VinIntake.Multiple());
        assertSystem(chat.post(identity, ID, UUID.randomUUID(), "VIN"), ChatTexts.Notice.VIN_AGAIN, false);
        when(vehicles.register(any(), anyString())).thenReturn(new VinIntake.None());
        when(agent.reply(any())).thenReturn(new AgentReply.Handoff(AgentReply.Reason.CUSTOMER_REQUEST));
        assertSystem(chat.post(identity, ID, UUID.randomUUID(), "nhân viên"), ChatTexts.Notice.HANDED_OFF, true);

        verify(store, never()).insertAnswer(any(), any(), anyString());
    }

    /**
     * A-93: a model answer is TEXT whatever it says, even word for word a fixed sentence, so the model can never
     * make its text look like a backend notice (the kind comes from the code path, not from the text).
     */
    @Test
    void aModelAnswerIsTextEvenWhenItCopiesAFixedSentence() {
        when(agent.reply(any())).thenReturn(new AgentReply.Answer(ChatTexts.HANDED_OFF, null));

        ChatTurn turn = chat.post(identity, ID, UUID.randomUUID(), "Xin chào");

        assertThat(turn.replyKind()).isEqualTo(MessageKind.TEXT);
        assertThat(turn.handedOff()).isFalse();
        verify(store).insertAnswer(eq(ID), any(), eq(ChatTexts.HANDED_OFF));
        verify(store, never()).insertNotice(any(), any(), any(), anyBoolean());
        verify(handoffs, never()).open(any(), any(), any());
    }

    /** A-93: a repeated client event answers with the stored kind, a fixed sentence or a model answer alike. */
    @Test
    void aRepeatedEventAnswersWithTheStoredKind() {
        Instant started = Instant.parse("2026-11-19T07:59:00Z");
        when(store.admit(any(), any(), any(), any(), anyString(), anyBoolean(), any()))
                .thenReturn(new ConversationStore.Admission.Duplicate(new ConversationStore.PreviousTurn(
                        UUID.randomUUID(), started, Optional.of(ChatTexts.WITH_STAFF), MessageKind.SYSTEM, true)))
                .thenReturn(new ConversationStore.Admission.Duplicate(new ConversationStore.PreviousTurn(
                        UUID.randomUUID(), started, Optional.of("Chào bạn"), MessageKind.TEXT, false)));

        ChatTurn fixed = chat.post(identity, ID, UUID.randomUUID(), "Xin chào");
        ChatTurn model = chat.post(identity, ID, UUID.randomUUID(), "Xin chào");

        assertThat(fixed.duplicate()).isTrue();
        assertThat(fixed.replyKind()).isEqualTo(MessageKind.SYSTEM);
        assertThat(model.duplicate()).isTrue();
        assertThat(model.replyKind()).isEqualTo(MessageKind.TEXT);
        verify(store, never()).insertAnswer(any(), any(), anyString());
        verify(store, never()).insertNotice(any(), any(), any(), anyBoolean());
    }

    /** A-93: an abandoned turn is completed as handed off on its replay, with the SYSTEM kind of that sentence. */
    @Test
    void anAbandonedTurnCompletedOnReplayIsASystemMessage() {
        when(store.admit(any(), any(), any(), any(), anyString(), anyBoolean(), any()))
                .thenReturn(new ConversationStore.Admission.Duplicate(new ConversationStore.PreviousTurn(
                        UUID.randomUUID(), Instant.parse("2026-11-19T07:00:00Z"), Optional.empty(), MessageKind.TEXT,
                        false)));

        ChatTurn turn = chat.post(identity, ID, UUID.randomUUID(), "Xin chào");

        assertThat(turn.duplicate()).isTrue();
        assertThat(turn.reply()).isEqualTo(ChatTexts.HANDED_OFF);
        assertThat(turn.replyKind()).isEqualTo(MessageKind.SYSTEM);
    }

    /** A-93: the read view carries the stored kind, nothing derived from the text. */
    @Test
    void theViewCarriesTheStoredKind() {
        Instant at = Instant.parse("2026-11-19T08:00:00.700Z");
        Chat.ChatMessage system = ChatService.view(new ConversationStore.StoredMessage(
                ConversationStore.Direction.BOT, MessageKind.SYSTEM, ChatTexts.HANDED_OFF, at));
        Chat.ChatMessage copied = ChatService.view(new ConversationStore.StoredMessage(
                ConversationStore.Direction.BOT, MessageKind.TEXT, ChatTexts.HANDED_OFF, at));

        assertThat(system.kind()).isEqualTo(MessageKind.SYSTEM);
        assertThat(copied.kind()).isEqualTo(MessageKind.TEXT);
        assertThat(system.sentAt()).isEqualTo(Instant.parse("2026-11-19T08:00:00Z"));
    }

    private void assertSystem(ChatTurn turn, ChatTexts.Notice notice, boolean handedOff) {
        assertThat(turn.reply()).isEqualTo(notice.text());
        assertThat(turn.replyKind()).isEqualTo(MessageKind.SYSTEM);
        assertThat(turn.handedOff()).isEqualTo(handedOff);
        verify(store).insertNotice(eq(ID), eq(turn.turnId()), eq(notice), eq(handedOff));
    }
}
