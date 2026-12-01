# Batch G · Đơn hàng của nhân viên (EP-10e)

Cập nhật 01/12/2026. Thiết kế trên canvas Design trong Claude "AutoParts – Batch G" (artifact riêng của chủ dự án; Claude Design bản riêng đã chuyển vào Claude), dùng AutoParts Agent Design System bản `1795426540-5cc3`, chép từ canvas batch F nên giống hệt F2–F6. Bản sao trong repo: `docs/design/prototypes/G*.dc.html` (trong bản sao, `Main.dc.html` của canvas đổi tên thành `G1-Awaiting.dc.html` và hai chỗ trỏ tới nó được sửa theo).

**Trạng thái:** có trên canvas; chưa chạy thử trong trình duyệt; **đã phê duyệt 01/12/2026** (chủ dự án, "theo đề xuất", A-93). Căn cứ: brief `docs/ui-implementation/design-briefs/P0-T05-batch-g-staff-orders.md` (Q1A–Q4A, FE-UI-D30..D33) và năm đề xuất thêm FE-UI-D34..D38. Là DESIGN PROPOSAL: không thay ADR, `docs/contracts/` hay `docs/security/RBAC_MATRIX.md`.

## Phạm vi và căn cứ

- Hai màn hình cho **SALES của team phục vụ khách** (RBAC_MATRIX EP-08a, EP-08b; A-43). Vai trò khác → trạng thái 403 của khung (SH-03), không gọi API.
- Thay batch D (D1–D4) vì batch D lệch UX-03 (SALES không tạo đơn), UX-08 (không tạo lại/thử lại khi kết quả ERP chưa rõ) và UX-10 (không đọc trạng thái duyệt từ ERP).
- Chỉ hiển thị trường API trả về, đối chiếu lại với `main` `f873f1b` ngày 01/12/2026 (không đổi từ `c5dfaad`):
  - `AwaitingView{requestId, quoteRef, quoteVersion, erpOrderRef, since}` (`StaffDecisionController`);
  - `UnknownView{requestId, quoteRef, quoteVersion, externalRef, since, reportedErpOrderRef}` (`OrderReconciliationController`).
- Không vẽ: giá, tổng tiền, VAT, dòng hàng, tên/mã khách, team, công nợ, trạng thái hay lý do đọc từ ERP, "Mở trên ERP", nút tạo đơn/tạo lại/thử lại/gửi lại ERP, ghi chú, lịch sử, bộ lọc, tìm kiếm, phân trang, sắp xếp, xuất file, mã HTTP, tên endpoint, tên trạng thái kỹ thuật.
- Dữ liệu mô phỏng (`BG-2026-…`, `DN-DEMO-…`, `APAS-DEMO-…`). Không phải bằng chứng phân quyền hay audit đã hoạt động.

## G1 · Đơn chờ ghi quyết định duyệt

Artboard: `G1-Awaiting.dc.html` (1440), `G1-Awaiting-1024.dc.html` (sidebar thu gọn), `G1-Confirm.dc.html` · Đã thiết kế

| | |
|---|---|
| Điểm vào | Mục sidebar "Đơn chờ ghi duyệt" (nhóm Kinh doanh, biểu tượng `clipboard-list`). Đọc `GET /api/internal/orders/awaiting-decision` khi vào trang, sau một lần ghi thành công và khi bấm "Tải lại". Không tự làm mới (mỗi lần đọc ghi audit `STAFF_LIST_READ`, A-52). |
| Dữ liệu hiển thị | PageHeader "Đơn chờ ghi quyết định duyệt" + "Tải lại". Alert info "Bạn duyệt hoặc từ chối đơn trên ERP, rồi ghi lại kết quả ở đây". Bảng: **Báo giá** (mã BG, dòng phụ "phiên bản N"), **Số đơn ERP** (`.ap-code`), **ERP tạo lúc** (`dd/mm/yyyy hh:mm`; `since = null` → "—"), **Ghi quyết định** (hai nút secondary sm "Ghi đã duyệt" `circle-check`, "Ghi đã từ chối" `circle-x`). Không hiện `requestId` (D30). Chú thích cuối bảng: chỉ đơn của khách nhóm bạn; danh sách không tự làm mới. |
| Thao tác | Bấm nút trên dòng → hộp xác nhận (G1-Confirm): tone warning, `role="alertdialog"`, tiêu đề "Ghi đơn {số đơn ERP} đã được duyệt trên ERP?" / "… đã bị từ chối trên ERP?", mô tả "Chỉ ghi khi bạn đã … đơn này trên ERP. Sau khi ghi, không hoàn tác hay sửa được.", hộp nested Báo giá + Số đơn ERP, nút "Hủy" và nút primary lặp động từ ("Ghi đã duyệt" / "Ghi đã từ chối", D36). Không có ô ghi chú hay lý do. Gửi `POST …/{requestId}/staff-decision {"decision": "APPROVED" \| "REJECTED"}`. |
| Đang gửi | Nút primary `loading` "Đang ghi…", "Hủy" khóa, Esc không đóng hộp thoại. |
| Thành công (chỉ sau 2xx) | Hộp thoại đóng; toast success "Đã ghi đơn {số đơn ERP} được duyệt" / "… bị từ chối", mô tả nêu đơn đã rời danh sách; dòng biến mất; focus về dòng kế tiếp, hoặc tiêu đề trang nếu danh sách rỗng. Không gửi tin cho khách. |
| Lỗi | Xem G-States: 404, 409 → toast (D37); chưa rõ đã ghi được chưa → cảnh báo trong hộp thoại (D37). Bấm đúp cùng quyết định → 200, coi như thành công. |
| Quyền | SALES team khách; đơn team khác và đơn không tồn tại cùng trả 404, giao diện không phân biệt. |

## G2 · Đơn chưa rõ kết quả ERP (đối soát)

Artboard: `G2-Unknown.dc.html` (1440), `G2-Unknown-1024.dc.html`, `G2-Reconcile.dc.html` · Đã thiết kế

| | |
|---|---|
| Điểm vào | Mục sidebar "Đơn cần đối soát" (`circle-pause`). Đọc `GET /api/internal/orders/unknown` theo cùng quy tắc G1. |
| Dữ liệu hiển thị | PageHeader "Đơn cần đối soát" + "Tải lại". Alert info "Tra đơn trên ERP bằng mã tra cứu, rồi ghi lại đơn có hay không có" (không gửi lại sang ERP; đơn có trong ERP chuyển sang Đơn chờ ghi duyệt). Bảng: **Báo giá** (mã + phiên bản), **Mã tra cứu ERP** (`externalRef`, `.ap-code`, IconButton `copy` "Sao chép mã tra cứu …"; khi có `reportedErpOrderRef`: Badge info "ERP đã báo số đơn …"), **Chưa rõ từ** (`since`, `null` → "—"), **Thao tác** (nút secondary sm "Ghi kết quả đối soát" `square-check`). |
| Thao tác | Hộp đối soát (G2-Reconcile): tone warning, tiêu đề "Ghi kết quả đối soát cho mã {mã tra cứu}", Báo giá + phiên bản, nhóm Radio "Kết quả trên ERP": **Có trong ERP** ("Nhập số đơn ERP đã cấp cho đơn này.") / **Không có trong ERP** ("ERP không có đơn nào với mã tra cứu này."). Chọn "Có trong ERP" → Input bắt buộc "Số đơn ERP" (`mono`, helper "Tối đa 64 ký tự: chữ không dấu, số và : _ . -"). Chọn "Không có trong ERP" → ô số đơn ẩn và không gửi (D38). Nút "Hủy" + primary "Ghi kết quả đối soát". Gửi `POST …/{requestId}/reconcile` với `{"outcome":"CREATED","erpOrderRef":"…"}` hoặc `{"outcome":"ABSENT"}`. |
| ERP đã báo số đơn (D32) | Chọn sẵn "Có trong ERP"; "Không có trong ERP" tắt với mô tả "Không chọn được: ERP đã báo số đơn cho mã tra cứu này."; Input `restricted` mang đúng số đó, lý do "Số đơn do ERP báo về, không sửa được". |
| Kiểm tra trên giao diện | Trước khi gửi: chưa chọn kết quả → "Chọn một kết quả trước khi ghi." (`role="alert"` dưới nhóm Radio); thiếu số đơn → "Nhập số đơn ERP khi chọn Có trong ERP."; sai ký tự hoặc quá 64 → "Số đơn chỉ gồm chữ không dấu, số và : _ . -, tối đa 64 ký tự." (cùng quy tắc với backend `^[A-Za-z0-9:_.-]{1,64}$`, `DraftOrderOutcome.ERP_ORDER_REF`, đã đối chiếu 01/12/2026). |
| Đang gửi / thành công | Như G1. Toast "Đã ghi đơn có trong ERP: {số đơn}" kèm liên kết (action) "Xem Đơn chờ ghi duyệt", không tự mở G1; hoặc "Đã ghi đơn không có trong ERP". Dòng rời danh sách. |
| Lỗi | Như G1, thêm 400 (máy chủ vẫn từ chối số đơn) → Alert error trong hộp thoại; 409 cả khi lựa chọn khác số ERP đã báo. |

## G-States · Trạng thái dùng chung

Artboard: `G-States.dc.html`. Theo F6 (`F6-StaffStates`), chữ theo `design-system/guidelines/writing.md`.

| Trạng thái | Hiển thị |
|---|---|
| Đang tải | Skeleton tiêu đề + 5 dòng |
| Rỗng | EmptyState "Chưa có đơn chờ ghi quyết định" (G1, `clipboard-list`) / "Chưa có đơn cần đối soát" (G2, `circle-pause`) + "Tải lại" |
| Đủ 50 dòng | Alert info "Hiển thị 50 đơn cũ nhất" — "Ghi xong một số đơn rồi bấm Tải lại để xem các đơn tiếp theo." |
| Lỗi đọc | EmptyState error "Không tải được danh sách", "Mã tham chiếu: REQ-…" từ `traceId` + "Tải lại" |
| Quá thời gian (đọc) | EmptyState timeout "Yêu cầu quá thời gian" — "Chưa nhận được danh sách. Vui lòng tải lại." |
| 403 | EmptyState unauthorized (xám, khóa), không gọi API |
| 404 khi ghi | Hộp thoại đóng; toast warning "Đơn này không còn trong danh sách của bạn" + "Tải lại" (người dùng bấm mới đọc lại) |
| 409 khi ghi | Hộp thoại đóng; toast warning "Đơn đã có người ghi hoặc trạng thái đã đổi" + "Tải lại để kiểm tra"; không tự gửi lại |
| Chưa rõ đã ghi được chưa (mất mạng, quá hạn, 5xx) | Hộp thoại giữ mở; Alert warning "Chưa rõ đã ghi được chưa" + `REQ-…`; nút "Đóng" và "Tải lại để kiểm tra"; không tự gửi lại |
| 400 (G2) | Alert error "Chưa ghi được kết quả đối soát" trong hộp thoại |
| 401 | Lớp phủ hết phiên của khung (E5); sau khi đăng nhập lại không gửi lại thao tác đang dở |

## G-Labels · Nhãn tiếng Việt

Artboard: `G-Labels.dc.html`. Giá trị lạ ngoài bảng: decoder từ chối cả phản hồi (fail closed, như A-70) → trạng thái Lỗi đọc.

| Nhóm | Giá trị | Nhãn | Badge |
|---|---|---|---|
| Decision (gửi) | `APPROVED` | Đã duyệt | success |
| Decision (gửi) | `REJECTED` | Đã từ chối | neutral |
| `DecidedView.status` | `STAFF_APPROVED` | Đã ghi: duyệt trên ERP | success |
| `DecidedView.status` | `STAFF_REJECTED` | Đã ghi: từ chối trên ERP | neutral |
| Finding (gửi) | `CREATED` | Có trong ERP | info |
| Finding (gửi) | `ABSENT` | Không có trong ERP | neutral |
| `ReconciledView.status` | `RECONCILED_CREATED` | Đã đối soát: có trong ERP | info |
| `ReconciledView.status` | `RECONCILED_ABSENT` | Đã đối soát: không có trong ERP | neutral |

## Quyết định thiết kế (đã duyệt)

| ID | Quyết định |
|---|---|
| FE-UI-D30..D33 | Q1A–Q4A của brief (không hiện `requestId`; hai mục sidebar; khóa số đơn ERP đã báo; chữ nút "Ghi đã …") |
| FE-UI-D34 | Mục sidebar G1/G2 không có số đếm (số đếm cần đọc danh sách ngoài trang, thêm `STAFF_LIST_READ`) |
| FE-UI-D35 | Tên mục sidebar "Đơn chờ ghi duyệt" / "Đơn cần đối soát" (thay nhãn tạm "Đơn chờ quyết định" / "Đơn chưa rõ kết quả" trong sidebar mẫu của F2) |
| FE-UI-D36 | Nút xác nhận "Ghi đã từ chối" dùng primary, không danger: ghi lại việc đã làm trên ERP, không phải thao tác xóa |
| FE-UI-D37 | 404/409 khi ghi: đóng hộp thoại + toast warning có "Tải lại" (như D22); chưa rõ kết quả: giữ hộp thoại, cảnh báo + "Tải lại để kiểm tra" |
| FE-UI-D38 | Chọn "Không có trong ERP" thì ẩn ô Số đơn ERP và không gửi trường đó |

## Lệch và lưu ý khi code (P4)

- Hộp thoại trên canvas vẽ dạng khung tĩnh trên nền scrim (như F5), không phải `Dialog` mở thật. Code dùng `Dialog` của design system (`tone="warning"`, `role="alertdialog"`), focus vào "Hủy" khi mở, trả focus về nút đã bấm khi đóng.
- Liên kết "Xem Đơn chờ ghi duyệt" trên canvas đặt cạnh toast; code đặt trong `action` của Toast.
- `Radio` chưa chép vào `frontend/src/design-system/` (SCREEN_INVENTORY §3): chép trong P4 kèm review như các component khác. `IconButton` sao chép cần `navigator.clipboard`, không đọc lại clipboard.
- Mã BG trên canvas (`BG-2026-0412`) theo kiểu batch F; mã thật có dạng `^BG-[A-HJ-NP-Z2-9]{8}$` (`DraftOrderSubmission.QUOTE_REF`). Mock và test P4 dùng dạng thật.
- Độ rộng dưới 1024 px chưa vẽ (FE-UI-D08).
- Chưa đo độ tương phản trên trình duyệt; vòng focus vẫn chờ FE-UI-Q01.
