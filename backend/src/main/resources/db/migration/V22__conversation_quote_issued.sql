-- OUTPUT-ORDER-CLAIM-CROSS-TURN (owner decisions 2026-12-01 "theo đề xuất" = 1A–4A, DECISIONS_REQUIRED A-97). Module
-- conversation. The first time the agent issues a quote in a conversation, the conversation records when; from then on,
-- to the end of the conversation (3A), every turn checks the model's answer with the stricter order-claim rule (A-90),
-- so "ok em" after a quote from an earlier turn cannot be answered with "Dạ duyệt rồi". Written and read by the
-- conversation module only (no read of the quote module's tables); never sent to the model.
-- Existing rows: none is set (the quotes of older conversations live in the quote module); they keep the per-turn rule.
-- Additive: one nullable column, no row change.
-- Rollback: forward-only (rule 20). Code before this migration ignores the column. Locally, drop the synthetic
-- database/volume (`docker compose down -v`).
alter table conversation add column quote_issued_at timestamptz;
