package com.secureerp.agent.conversation.internal;

import com.secureerp.agent.conversation.Chat.MessageKind;
import com.secureerp.agent.identity.PrincipalId;
import com.secureerp.agent.identity.Team;
import com.secureerp.agent.platform.ConversationId;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * {@code conversation} and {@code message} (Flyway V9). Every read of a conversation filters by the
 * owning principal (rule 20: ownership on every row access); there is no lookup by id alone. Texts are
 * stored only after sanitizing (customer) or validation (bot); they are never logged.
 *
 * <p>Admission of a customer message and creation of a conversation are atomic (EP-04 reviews: security
 * M1, architecture M1/M3/M4): a short transaction holds an advisory lock per conversation (or per
 * principal for creation), so dedup, the one-turn-in-flight rule, the status read and the limits cannot
 * race. The model call itself runs outside any transaction.
 */
@Component
class ConversationStore {

    /** Advisory lock namespaces (tools 30_003, quote 30_006). */
    static final int TURN_LOCK = 30_010;
    static final int CREATE_LOCK = 30_011;

    enum Status {
        ACTIVE_BOT,
        HANDOFF_PENDING,
        /** EP-08a: a staff member claimed the handoff; the bot stays locked until they resolve it. */
        HUMAN_ACTIVE
    }

    enum Direction {
        CUSTOMER,
        BOT,
        /** EP-08a: written by the staff member holding the conversation; never part of the model history. */
        STAFF
    }

    record Conversation(ConversationId id, String customerDigest, Status status) {
    }

    /** A previous turn found by its client event ID; {@code botText} is empty while the turn runs. */
    record PreviousTurn(UUID turnId, Instant startedAt, Optional<String> botText, MessageKind botKind,
            boolean handedOff) {
    }

    /** {@code sentAt} is the row's {@code created_at} (UTC); {@code kind} as stored (V21, A-93). */
    record StoredMessage(Direction direction, MessageKind kind, String text, Instant sentAt) {
    }

    /** The conversation as read under the turn lock at admission. */
    private record TurnState(Status status, boolean quoteIssued) {
    }

    /** Limits checked at admission (ConversationProperties). */
    record TurnLimits(int perConversation, int perPrincipal, Instant since, Instant inFlightSince) {
    }

    /** Outcome of admitting one customer message. */
    sealed interface Admission {

        /** Stored; {@code status} is the conversation status read under the lock. */
        /**
         * {@code quoteIssued}: the agent issued a quote in an earlier turn (V22, A-97), read with the status under
         * the turn lock, so a turn admitted right after a quote turn sees it (review security L-1, QA M2).
         */
        record Admitted(long messageId, Status status, boolean quoteIssued) implements Admission {
        }

        record Duplicate(PreviousTurn turn) implements Admission {
        }

        /** Another turn of this conversation is still running. */
        record InProgress() implements Admission {
        }

        record RateLimited() implements Admission {
        }
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    ConversationStore(JdbcTemplate jdbc, TransactionTemplate transactions, Clock clock) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.clock = clock;
    }

    /** Creates a conversation unless the principal reached the hourly limit (atomic per principal). */
    Optional<ConversationId> create(PrincipalId owner, String customerDigest, String channel, Team team, int limit,
            Instant since) {
        return transactions.execute(tx -> {
            jdbc.queryForList("select pg_advisory_xact_lock(?, hashtext(?))", CREATE_LOCK, owner.pseudonym());
            Integer count = jdbc.queryForObject(
                    "select count(*) from conversation where owner_principal = ? and created_at > ?", Integer.class,
                    owner.pseudonym(), Timestamp.from(since));
            if (count != null && count >= limit) {
                return Optional.<ConversationId>empty();
            }
            byte[] bytes = new byte[16];
            random.nextBytes(bytes);
            ConversationId id = new ConversationId("cv_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes));
            Timestamp now = Timestamp.from(clock.instant());
            jdbc.update("insert into conversation (conversation_id, owner_principal, customer_digest, channel, status, "
                            + "team, created_at, updated_at) values (?, ?, ?, ?, 'ACTIVE_BOT', ?, ?, ?)",
                    id.value(), owner.pseudonym(), customerDigest, channel, team == null ? null : team.value(), now,
                    now);
            return Optional.of(id);
        });
    }

    Optional<Conversation> findOwned(PrincipalId owner, ConversationId id) {
        return jdbc.query("select conversation_id, customer_digest, status from conversation "
                                + "where conversation_id = ? and owner_principal = ?",
                        (rs, row) -> new Conversation(new ConversationId(rs.getString(1)), rs.getString(2),
                                Status.valueOf(rs.getString(3))),
                        id.value(), owner.pseudonym())
                .stream().findFirst();
    }

    /**
     * Admits one customer message: dedup by client event, at most one turn in flight per conversation
     * (an unanswered message newer than {@code inFlightSince}), limits per conversation and per principal,
     * then insert. The conversation status is read under the same lock.
     */
    Admission admit(PrincipalId owner, ConversationId id, UUID turnId, UUID clientEventId, String text,
            boolean blocked, TurnLimits limits) {
        return Objects.requireNonNull(transactions.execute(tx -> {
            jdbc.queryForList("select pg_advisory_xact_lock(?, hashtext(?))", TURN_LOCK, id.value());
            Optional<PreviousTurn> previous = findTurn(id, clientEventId);
            if (previous.isPresent()) {
                return new Admission.Duplicate(previous.get());
            }
            // STAFF-MSG-ID review L-1: since V20 a staff message carries an event ID too; a customer event that
            // reuses it is not a turn of the customer and stores nothing (409, like a turn in progress).
            Integer otherDirection = jdbc.queryForObject("select count(*) from message where conversation_id = ? "
                    + "and client_event_id = ?", Integer.class, id.value(), clientEventId);
            if (otherDirection != null && otherDirection > 0) {
                return new Admission.InProgress();
            }
            Integer inFlight = jdbc.queryForObject("select count(*) from message c where c.conversation_id = ? "
                    + "and c.direction = 'CUSTOMER' and c.created_at > ? and not exists (select 1 from message b "
                    + "where b.turn_id = c.turn_id and b.direction = 'BOT')", Integer.class, id.value(),
                    Timestamp.from(limits.inFlightSince()));
            if (inFlight != null && inFlight > 0) {
                return new Admission.InProgress();
            }
            Integer inConversation = jdbc.queryForObject("select count(*) from message where conversation_id = ? "
                    + "and direction = 'CUSTOMER' and created_at > ?", Integer.class, id.value(),
                    Timestamp.from(limits.since()));
            Integer byPrincipal = jdbc.queryForObject("select count(*) from message m join conversation c "
                    + "on c.conversation_id = m.conversation_id where c.owner_principal = ? "
                    + "and m.direction = 'CUSTOMER' and m.created_at > ?", Integer.class, owner.pseudonym(),
                    Timestamp.from(limits.since()));
            if ((inConversation != null && inConversation >= limits.perConversation())
                    || (byPrincipal != null && byPrincipal >= limits.perPrincipal())) {
                return new Admission.RateLimited();
            }
            TurnState state = jdbc.queryForObject("select status, quote_issued_at is not null "
                    + "from conversation where conversation_id = ? and owner_principal = ?",
                    (rs, row) -> new TurnState(Status.valueOf(rs.getString(1)), rs.getBoolean(2)),
                    id.value(), owner.pseudonym());
            Long messageId = jdbc.queryForObject("insert into message (conversation_id, turn_id, direction, "
                            + "client_event_id, text, blocked, created_at) values (?, ?, 'CUSTOMER', ?, ?, ?, ?) "
                            + "returning message_id", Long.class,
                    id.value(), turnId, clientEventId, text, blocked, Timestamp.from(clock.instant()));
            return new Admission.Admitted(Objects.requireNonNull(messageId), state.status(), state.quoteIssued());
        }));
    }

    Optional<PreviousTurn> findTurn(ConversationId id, UUID clientEventId) {
        return jdbc.query("select c.turn_id, c.created_at, b.text, b.handed_off, b.kind from message c "
                                + "left join message b on b.turn_id = c.turn_id and b.direction = 'BOT' "
                                + "where c.conversation_id = ? and c.client_event_id = ? and c.direction = 'CUSTOMER'",
                        (rs, row) -> new PreviousTurn(rs.getObject(1, UUID.class), rs.getTimestamp(2).toInstant(),
                                Optional.ofNullable(rs.getString(3)), kind(rs.getString(5)), rs.getBoolean(4)),
                        id.value(), clientEventId)
                .stream().findFirst();
    }

    /**
     * OUTPUT-ORDER-CLAIM-CROSS-TURN (A-97): records the first time the agent issued a quote in this conversation, so
     * the later turns check order claims strictly (A-90). Idempotent (the first time stays), guarded by the owner; no
     * version bump: it changes no state the customer or staff act on.
     */
    void markQuoteIssued(PrincipalId owner, ConversationId id) {
        jdbc.update("update conversation set quote_issued_at = ? where conversation_id = ? and owner_principal = ? "
                + "and quote_issued_at is null", Timestamp.from(clock.instant()), id.value(), owner.pseudonym());
    }

    /**
     * Locks the bot (EP-04 architecture review M3): the status change and the handoff record are written
     * by the caller in one transaction; idempotent, guarded by the owner.
     */
    void markHandoffPending(PrincipalId owner, ConversationId id) {
        jdbc.update("update conversation set status = 'HANDOFF_PENDING', row_version = row_version + 1, updated_at = ? "
                        + "where conversation_id = ? and owner_principal = ? and status = 'ACTIVE_BOT'",
                Timestamp.from(clock.instant()), id.value(), owner.pseudonym());
    }

    /**
     * Locks the bot for a server-side trigger that has no session principal (EP-07: the confirmation of
     * a quote needs staff). Guarded by the customer the conversation is bound to (A-35), which the caller
     * takes from the quote row, never from a request. Idempotent.
     */
    void markHandoffPendingForCustomer(ConversationId id, String customerDigest) {
        jdbc.update("update conversation set status = 'HANDOFF_PENDING', row_version = row_version + 1, updated_at = ? "
                        + "where conversation_id = ? and customer_digest = ? and status = 'ACTIVE_BOT'",
                Timestamp.from(clock.instant()), id.value(), customerDigest);
    }

    /** Whether the conversation exists and is bound to this customer (A-35). */
    boolean boundTo(ConversationId id, String customerDigest) {
        Integer found = jdbc.queryForObject("select count(*) from conversation where conversation_id = ? "
                + "and customer_digest = ?", Integer.class, id.value(), customerDigest);
        return found != null && found == 1;
    }

    boolean exists(ConversationId id) {
        Integer found = jdbc.queryForObject("select count(*) from conversation where conversation_id = ?",
                Integer.class, id.value());
        return found != null && found == 1;
    }

    /**
     * The team serving the conversation's customer, fixed when the conversation was created (EP-08a, D-08
     * PoC default); empty only for a conversation created before teams existed.
     */
    Optional<Team> teamOf(ConversationId id) {
        return jdbc.queryForList("select team from conversation where conversation_id = ?", String.class, id.value())
                .stream().filter(Objects::nonNull).findFirst().map(Team::new);
    }

    /** HANDOFF_PENDING → HUMAN_ACTIVE when staff claimed the handoff (called inside the claiming transaction). */
    boolean markHumanActive(ConversationId id) {
        return jdbc.update("update conversation set status = 'HUMAN_ACTIVE', row_version = row_version + 1, "
                        + "updated_at = ? where conversation_id = ? and status = 'HANDOFF_PENDING'",
                Timestamp.from(clock.instant()), id.value()) == 1;
    }

    /** Back to the bot when staff resolved the handoff (BR-22); called inside the resolving transaction. */
    boolean markBotActive(ConversationId id) {
        return jdbc.update("update conversation set status = 'ACTIVE_BOT', row_version = row_version + 1, "
                        + "updated_at = ? where conversation_id = ? and status = 'HUMAN_ACTIVE'",
                Timestamp.from(clock.instant()), id.value()) == 1;
    }

    /** Resolved, but another handoff was opened for it in the same transaction: wait for staff again. */
    boolean markWaitingForStaffAgain(ConversationId id) {
        return jdbc.update("update conversation set status = 'HANDOFF_PENDING', row_version = row_version + 1, "
                        + "updated_at = ? where conversation_id = ? and status = 'HUMAN_ACTIVE'",
                Timestamp.from(clock.instant()), id.value()) == 1;
    }

    /**
     * Stores a staff message, only while the conversation is HUMAN_ACTIVE (the caller has checked that the
     * staff member holds the handoff). The text is stored as written: staff may quote a price to the
     * customer, which is why direction STAFF never enters the model history (BR-36).
     */
    StaffInsert insertStaff(ConversationId id, UUID clientEventId, String text) {
        Objects.requireNonNull(clientEventId, "clientEventId");
        // STAFF-MSG-ID (A-91): the same event again is the message already stored, not a second one. The caller
        // holds the handoff lock; the unique (conversation_id, client_event_id) still decides a race.
        Optional<StaffInsert> previous = previousEvent(id, clientEventId, text);
        if (previous.isPresent()) {
            return previous.get();
        }
        int inserted = jdbc.update("insert into message (conversation_id, turn_id, direction, client_event_id, text, "
                        + "created_at) select conversation_id, ?, 'STAFF', ?, ?, ? from conversation "
                        + "where conversation_id = ? and status = 'HUMAN_ACTIVE' "
                        + "on conflict (conversation_id, client_event_id) do nothing", UUID.randomUUID(), clientEventId,
                text, Timestamp.from(clock.instant()), id.value());
        if (inserted == 1) {
            return StaffInsert.STORED;
        }
        return previousEvent(id, clientEventId, text).orElse(StaffInsert.NOT_ACTIVE);
    }

    /** A message with this event ID: the same staff text is a duplicate, anything else reuses the ID. */
    private Optional<StaffInsert> previousEvent(ConversationId id, UUID clientEventId, String text) {
        return jdbc.query("select direction, text from message where conversation_id = ? and client_event_id = ?",
                        (rs, row) -> "STAFF".equals(rs.getString(1)) && text.equals(rs.getString(2))
                                ? StaffInsert.DUPLICATE : StaffInsert.ID_REUSED,
                        id.value(), clientEventId)
                .stream().findFirst();
    }

    /** Outcome of {@link #insertStaff}. */
    enum StaffInsert {
        STORED,
        /** The same event ID with the same text: already stored, nothing written. */
        DUPLICATE,
        /** The event ID belongs to another message (other text or a customer message): nothing written. */
        ID_REUSED,
        /** The conversation is not with staff (HUMAN_ACTIVE): nothing written. */
        NOT_ACTIVE
    }

    /** Stores a validated model answer as the turn's reply: always TEXT, never handed off (A-93). */
    void insertAnswer(ConversationId id, UUID turnId, String text) {
        insertBot(id, turnId, MessageKind.TEXT, text, false);
    }

    /**
     * Stores a fixed backend sentence as the turn's reply: SYSTEM (A-93). Only a {@link ChatTexts.Notice} can be
     * a SYSTEM row, so no other text can be stored as one (security review L-1).
     */
    void insertNotice(ConversationId id, UUID turnId, ChatTexts.Notice notice, boolean handedOff) {
        insertBot(id, turnId, MessageKind.SYSTEM, notice.text(), handedOff);
    }

    /**
     * Stores the turn's reply once (unique (turn, direction)); a second write for the same turn is ignored. The
     * kind comes from the caller's code path (fixed sentence or model answer), never from the text (A-93).
     */
    private void insertBot(ConversationId id, UUID turnId, MessageKind kind, String text, boolean handedOff) {
        jdbc.update("insert into message (conversation_id, turn_id, direction, kind, text, handed_off, created_at) "
                        + "values (?, ?, 'BOT', ?, ?, ?, ?) on conflict (turn_id, direction) do nothing",
                id.value(), turnId, Objects.requireNonNull(kind, "kind").name(), text, handedOff,
                Timestamp.from(clock.instant()));
    }

    /** A running turn has no bot row yet (null kind, empty text): TEXT, never shown. */
    private static MessageKind kind(String stored) {
        return stored == null ? MessageKind.TEXT : MessageKind.valueOf(stored);
    }

    /**
     * ADR-011: the last {@code limit} sanitized, not blocked customer texts up to and including this turn's
     * message, oldest first. Bounded by the turn's message ID so a concurrent turn can never become this
     * turn's "current" message (architecture review M1).
     */
    List<String> customerTextsUpTo(ConversationId id, long messageId, int limit) {
        List<String> newestFirst = jdbc.queryForList("select text from message where conversation_id = ? "
                + "and direction = 'CUSTOMER' and not blocked and message_id <= ? order by message_id desc limit ?",
                String.class, id.value(), messageId, limit);
        return newestFirst.reversed();
    }

    /**
     * Customer, bot and staff messages, oldest first: for the owning customer and for the staff member
     * holding the conversation (both callers check their own access first).
     */
    List<StoredMessage> messages(ConversationId id, int limit) {
        List<StoredMessage> newestFirst = jdbc.query("select direction, kind, text, created_at from message "
                        + "where conversation_id = ? and direction in ('CUSTOMER', 'BOT', 'STAFF') "
                        + "order by message_id desc limit ?",
                (rs, row) -> new StoredMessage(Direction.valueOf(rs.getString(1)), kind(rs.getString(2)),
                        rs.getString(3), rs.getTimestamp(4).toInstant()), id.value(), limit);
        return newestFirst.reversed();
    }
}
