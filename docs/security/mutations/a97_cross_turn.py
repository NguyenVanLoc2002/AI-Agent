"""A-97 (OUTPUT-ORDER-CLAIM-CROSS-TURN) mutants: a quote issued in an earlier turn makes the order-claim check strict.

The store mutants are only visible with PostgreSQL, so the integration tests of the conversation module run too. With
`verify`, a failing unit test stops Maven before the integration tests: the count of a mutant killed by a unit test
covers the unit tests only.

Not listed: dropping the owner guard of `markQuoteIssued` (only the owner's own turn reaches it over HTTP, so no test
can tell; the same holds for the other owner-guarded conversation updates).
"""

AGENT = "backend/src/main/java/com/secureerp/agent/agent/internal/DefaultAgent.java"
CHAT = "backend/src/main/java/com/secureerp/agent/conversation/internal/ChatService.java"
STORE = "backend/src/main/java/com/secureerp/agent/conversation/internal/ConversationStore.java"
TESTS = "ChatServiceTest,DefaultAgentTest"
IT_TESTS = "OrderClaimCrossTurnIT,ChatFlowIT"
# ChatServiceTest + DefaultAgentTest (42) + OrderClaimCrossTurnIT and ChatFlowIT (24) + the artifact scan (1) on
# 2026-12-01: the exact count (review QA L8).
MIN_TESTS = 67

MARK = r'''                store.markQuoteIssued(identity.principal(), id);
                Optional<QuoteCard> card'''

MUTANTS = [
    ("agent ignores the earlier quote", AGENT, [(r'''turn.quoteIssuedEarlier() || OutputValidator''', r'''OutputValidator''')]),
    ("agent: the earlier quote replaces the customer words", AGENT,
     [(r'''turn.quoteIssuedEarlier() || OutputValidator.orderTopic(turn.customerTexts())''', r'''turn.quoteIssuedEarlier()''')]),
    ("agent: and instead of or", AGENT, [(r'''turn.quoteIssuedEarlier() || OutputValidator''',
                                          r'''turn.quoteIssuedEarlier() && OutputValidator''')]),
    ("agent handoffs report no quote", AGENT, [(r'''return new AgentReply.Handoff(reason, quoteIssued);''',
                                                r'''return new AgentReply.Handoff(reason, false);''')]),
    ("chat passes false to the agent", CHAT, [(r'''maskedVin, admitted.quoteIssued()));''', r'''maskedVin, false));''')]),
    ("chat records no quote", CHAT, [(MARK, r'''                Optional<QuoteCard> card''')]),
    ("chat records only a rendered card", CHAT, [(MARK, r'''                Optional<QuoteCard> card'''),
                                                 (r'''                yield answer(id, turnId, text.text(), card.get());''',
                                                  r'''                store.markQuoteIssued(identity.principal(), id);
                yield answer(id, turnId, text.text(), card.get());''')]),
    ("chat records an answer without a quote", CHAT, [(r'''            case AgentReply.Answer text -> {
''', r'''            case AgentReply.Answer text -> {
                store.markQuoteIssued(identity.principal(), id);
''')]),
    ("chat does not record a handed-off quote", CHAT, [(r'''                if (handoff.quoteIssued()) {''', r'''                if (false) {''')]),
    ("chat records every handoff", CHAT, [(r'''                if (handoff.quoteIssued()) {''', r'''                if (true) {''')]),
    ("store reads no flag at admission", STORE, [(r'''new TurnState(Status.valueOf(rs.getString(1)), rs.getBoolean(2))''',
                                                  r'''new TurnState(Status.valueOf(rs.getString(1)), false)''')]),
    ("store reads the flag inverted", STORE, [(r'''"select status, quote_issued_at is not null "''',
                                               r'''"select status, quote_issued_at is null "''')]),
    ("store writes no flag", STORE, [(r'''"update conversation set quote_issued_at = ? where conversation_id = ? and owner_principal = ? "''',
                                      r'''"update conversation set quote_issued_at = ? where false and conversation_id = ? and owner_principal = ? "''')]),
    ("store marks every conversation of the owner", STORE,
     [(r'''"update conversation set quote_issued_at = ? where conversation_id = ? and owner_principal = ? "''',
       r'''"update conversation set quote_issued_at = ? where (conversation_id = ? or true) and owner_principal = ? "''')]),
]
