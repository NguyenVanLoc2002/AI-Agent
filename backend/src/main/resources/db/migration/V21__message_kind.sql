-- CHAT-SYSTEM-TEXT (owner decisions 2026-12-01 "theo đề xuất" = 1A–5A, DECISIONS_REQUIRED A-93). Module conversation.
-- A bot row is either a model answer (TEXT) or one of the backend's fixed sentences (SYSTEM, ChatTexts). Only the
-- server sets the kind when it stores the row, so a model answer can never be shown as a system notice, even when
-- its text equals a fixed sentence. Customer and staff rows are always TEXT.
-- Existing rows: a bot row becomes SYSTEM only when its text is exactly one of the four fixed sentences and its
-- handed_off flag is the one that sentence was stored with (security review L-2: not every handed-off row; and a
-- model answer, always stored with handed_off = false, that copied a handoff sentence stays TEXT). Residual: an older
-- model answer that is word for word the VIN prompt becomes SYSTEM (same text, same flag; synthetic demo data).
-- An older copy of a sentence that was worded differently stays TEXT (the safe direction).
-- Additive: one column with a default, one check, one data update of synthetic demo rows. On a large table the check
-- would be added NOT VALID and validated separately, and the update run in batches (review L-3); not needed here.
-- Rollback: forward-only (rule 20). Code before this migration ignores the column (default TEXT). Locally, drop the
-- synthetic database/volume (`docker compose down -v`).
alter table message add column kind varchar(10) not null default 'TEXT';
alter table message add constraint message_kind check (kind = 'TEXT' or (kind = 'SYSTEM' and direction = 'BOT'));
update message set kind = 'SYSTEM' where direction = 'BOT' and ((handed_off and text in (
    'Yêu cầu của bạn đã được chuyển cho nhân viên tư vấn. Nhân viên sẽ phản hồi bạn sớm.',
    'Cuộc trò chuyện đang chờ nhân viên tư vấn. Nhân viên sẽ phản hồi bạn sớm.',
    'Nhân viên tư vấn đã nhận được tin nhắn của bạn.'))
    or (not handed_off
        and text = 'Số VIN chưa hợp lệ hoặc có nhiều hơn một số VIN. Vui lòng gửi lại đúng một số VIN gồm 17 ký tự.'));
