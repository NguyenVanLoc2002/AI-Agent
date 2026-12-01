# Tiến độ triển khai Frontend

> Cập nhật: 2026-12-01 · Kế hoạch: `IMPLEMENTATION_PLAN.md` · Chỉ đánh dấu `[x]` khi lệnh kiểm tra đã chạy và exit code đã xem; ghi bằng chứng ở cột cuối hoặc trong `docs/SESSION_HANDOFF.md`.

Ký hiệu: `[ ]` chưa làm · `[~]` đang làm · `[x]` xong (VERIFIED) · `[!]` BLOCKED · `[-]` ngoài phạm vi

## Tổng quan
| Phase | Trạng thái | Bắt đầu | Xong | Bằng chứng |
|---|---|---|---|---|
| P0 Chốt điều kiện | XONG | 2026-11-26 | 2026-11-26 | A-80, `DECISIONS.md` |
| P1 Design System | XONG (duyệt + commit `0bac97f`) | 2026-11-26 | 2026-11-26 | `evidence/P1-quality-gate.md`, A-81 |
| P2 App Layout | XONG (duyệt + commit) | 2026-11-26 | 2026-11-26 | `evidence/P2-quality-gate.md`, A-84 |
| FE-REACT19 (trước P3) | XONG (PR #70 merged) | 2026-11-26 | 2026-11-26 | `evidence/FE-REACT19.md`, A-85 |
| P3 Batch F vào khung | XONG (duyệt + commit) | 2026-11-26 | 2026-11-27 | `evidence/P3-quality-gate.md`, A-87 |
| P4 Đơn hàng NV (EP-10e) | XONG (duyệt 2026-12-01, PR #81, A-96) | 2026-12-01 | 2026-12-01 | `docs/design/specs/60-batch-g-don-hang-nhan-vien.md`, A-94, A-96 |
| P5 Batch A–E | BLOCKED (UX-xx, contract) | — | — | — |
| P6 Chất lượng | Liên tục | — | — | — |
| W-BIZ Xung đột A–E | Chờ quyết định chủ dự án | 2026-11-26 | — | `CONFLICT_RESOLUTION_MATRIX.md` |

## Đã có trước kế hoạch (không làm lại)
- [x] F5 OP-01 công tắc AI — EP-10a, A-67
- [x] F1 CH-01..04 chat khách — EP-10b, A-68
- [x] F2 HO-01, F3 HO-02 — EP-10c, A-69
- [x] F4 SI-01 — EP-10d, A-70
- [x] E2E backend thật, CSP, phục vụ bản build — A-71..A-75

## P0 · Chốt điều kiện
- [x] P0-T01 Chủ dự án chọn QĐ 1–8 (1A 2B 3A 4A 5A 6A 7A 8A, 2026-11-26)
- [x] P0-T02 A-80 trong `DECISIONS_REQUIRED.md` + `DECISIONS.md`
- [x] P0-T03 Dòng FE-UI-P1..P6, FE-UI-WBIZ trong backlog §2a
- [x] P0-T04 Worktree `AI-Agent-fe`, nhánh `feat/FE-UI-P1-design-system` từ `origin/main` `c4edc3b`
- [x] P0-T05 Brief thiết kế batch G (D06): `design-briefs/P0-T05-batch-g-staff-orders.md` (2026-11-27); Q1A–Q4A duyệt 2026-11-27 (FE-UI-D30..D33); vẽ trên canvas Design "AutoParts – Batch G" 2026-12-01 (P4-T00)

## P1 · Design System
- [x] P1-T01 tokens.css/bundle.css giống bản gốc; `ds:verify` 57 → 73 file
- [x] P1-T02 Export Field, Breadcrumb
- [x] P1-T03 Chép Toast (+ ToastViewport)
- [x] P1-T04 Chép PageHeader, Tabs, Tag, Card, Tooltip (sửa D11), DataTable (sửa D14), Checkbox (D10)
- [x] P1-T05 `sources.json` + `ds:verify` bắt file chép không khai báo
- [x] P1-T06 `breakpoints.ts`
- [x] P1-T07 `foundation.css` + `config/foundationCss.test.ts`
- [x] P1-T08 Định dạng tiền/thời gian — rà trong P3, không cần sửa (`evidence/P3-quality-gate.md` §6)
- [-] P1-T09 Trang tham chiếu — không làm

## P2 · App Layout & hạ tầng
- [x] P2-T00 `react-router-dom` 7.18.5 ghim, audit 0, CSP không đổi (D20)
- [x] P2-T01 Router (`HashRouter`)
- [x] P2-T02 Bảng route theo vai trò (`routes.ts`)
- [x] P2-T03 Guard hiển thị → SH-03 (chữ F6 403), không gọi API màn hình đó
- [x] P2-T04 StaffShell SH-01 (1024/1280/1440, thu gọn dưới 1280)
- [x] P2-T05 CustomerShell (390)
- [x] P2-T06 PageState (6 trạng thái theo F6; 409 là toast)
- [x] P2-T07 ToastViewport SH-08 + `useToast` (chỉ chữ cố định, D16)
- [x] P2-T08 ErrorBoundary → SH-04 (chữ PROPOSED, D15)
- [x] P2-T09 Hết phiên E5 (401): giữ địa chỉ; đăng xuất về `#/`
- [x] P2-T10 Mock `src/mocks/` (Vite mode `mock`) + `verify-no-mocks` trong build + plugin chặn build mock (D19)
- [x] P2-T11 F1–F5 chạy trong khung mới, không sửa page
- [x] P2-T12 README
- [x] P2-T13 Skip link, `main#noi-dung-chinh`, focus `h1` (D17), `document.title`
- [x] P2-T14 Playwright `e2e:shell`: 390/1024/1279/1280/1440, forced colors, bundle dưới CSP

## P3 · Batch F vào khung
- [x] P3-T01 E7 Đăng nhập
- [x] P3-T02 F5 Công tắc AI
- [x] P3-T03 F2 Hộp chờ (409 → toast, D22)
- [x] P3-T04 F3 Hội thoại (breadcrumb, mất quyền tại chỗ, D23–D24)
- [x] P3-T05 F4 Inspector (không chép ToolCall, D26)
- [x] P3-T06 F1 Chat khách (header + ô soạn dính đáy, D25)
- [x] P3-T07 Gỡ cầu nối tạm — không còn gì để gỡ (đã hết từ P2)
- [x] P3-T08 Bảng lệch thiết kế — `evidence/P3-quality-gate.md` §5
- [x] Dư P2: focus sau đăng xuất/hết phiên/"Thử lại" (D28); khung đã đăng nhập dưới CSP (4 test bundle)
- [x] P1-T08 rà `money.ts`/thời gian — không sửa, ghi ở bằng chứng §6
- [x] Chủ dự án duyệt quality gate P3 (2026-11-27, "theo đề xuất")

## P4 · Đơn hàng NV (GATED)
- [x] P4-T00 Thiết kế batch G được duyệt 2026-12-01 (A-94, FE-UI-D34..D38): `docs/design/specs/60-batch-g-don-hang-nhan-vien.md`, `docs/design/prototypes/G*.dc.html`
- [x] P4-T01 Bảng trường API — `specs/60` §Phạm vi, đối chiếu lại `StaffDecisionController`, `OrderReconciliationController` (null có trong JSON, không có `fail-on-null`)
- [x] P4-T02 `api/orders.ts` + decoder fail closed (`orders.test.ts`)
- [x] P4-T03 Nhãn tiếng Việt — toast cố định `toast.tsx` (D40)
- [x] P4-T04 Page G1 `pages/orders/AwaitingDecisionPage.tsx`
- [x] P4-T05 Page G2 `pages/orders/UnknownOrdersPage.tsx` + `Radio` (D39)
- [x] P4-T06 Mock theo contract (`src/mocks/backend.ts`, kiểm bằng decoder)
- [x] P4-T07 E2E: `e2e:shell` (mock, 1440 + 1024); G1 với backend thật 2026-12-01 (A-98, 28 passed); G2 với backend thật → §2a FE-E2E-ORDERS-G2
- [x] P4-T08 backlog, README (TRACEABILITY trỏ sang IMPLEMENTATION_PLAN §3–§4)
- [x] Chủ dự án duyệt P4 (2026-12-01, "theo đề xuất": D39–D42, giữ câu chữ ngoài spec)

## W-BIZ · Xung đột A–E (song song)
- [x] W-BIZ-T01 Nhóm 0: UX-16, UX-07, UX-18, UX-05 (A-81)
- [x] W-BIZ-T01b UX-09 = (a) "chưa gồm VAT" (A-84)
- [ ] W-BIZ-T02 UX-15 + UC tra cứu phía NV
- [ ] W-BIZ-T03 Contract nháp nhóm A
- [~] FE-UI-Q01 Vòng focus: A-81 chọn A, brief đã viết; chờ Claude Design xuất bản mới

## P5 · Batch A–E (BLOCKED)
- [!] P5-A Tra cứu phụ tùng — UX-13, UX-15, UX-01
- [!] P5-B Trợ lý AI nhân viên — UX-01, UX-16, UX-17
- [!] P5-C Báo giá nhân viên — UX-04, UX-07, UX-09, UX-14
- [!] P5-D Đơn nháp nhân viên — UX-03, UX-08, UX-10, UX-18
- [!] P5-E Tổng quan, Hoạt động, Hồ sơ — UX-11, UX-12
- [-] C5, D2-Acting, E7-LoginLocked, E5-Warning, R10, Audit Test Dashboard

## P6 · Cổng chất lượng mỗi phase
| Kiểm tra | P1 | P2 | P3 | P4 |
|---|---|---|---|---|
| typecheck / unit / build / ds:verify | [x] 261 test | [x] 294 test | [x] 312 test | [ ] |
| axe mọi trạng thái | [x] jsdom, không contrast | [x] jsdom | [x] jsdom (test cũ + mới) | [ ] |
| bàn phím | [x] component | [x] skip link, focus | [x] focus F3/F2/F5, đăng xuất, hết phiên | [ ] |
| responsive | NOT RUN (jsdom; P2-T14) | [x] Playwright mock 9/9 | [x] e2e:shell 13/13 + ảnh 390–1440 | [ ] |
| khớp thiết kế | — | [x] khung (page: P3) | [x] F1–F5, E7; lệch có lý do §5 | [ ] |
| E2E backend thật | NOT RUN (D13: thiếu `APAS_DEMO_PASSWORD`) | NOT RUN (như P1) | NOT RUN (như P1); 2026-12-01 bộ chọn F1/F3 cũ được sửa, 28 passed (A-98) | [x] G1 28 passed (A-98); G2 chỉ mock (FE-E2E-ORDERS-G2) |
| review advisory | [x] sec 0H/0M/4L, UX 2H/7M/5L | [x] sec 0H/3M/5L, UX 0H/7M/6L | [x] sec 0H/1M/3L, UX 0H/3M/10L | [ ] |
