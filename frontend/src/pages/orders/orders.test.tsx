import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { ToastProvider } from '../../app/toast';
import { axeViolations, fakeBackend, hang, json, networkFailure, problem, type Handler } from '../../test/fakeBackend';
import { AwaitingDecisionPage } from './AwaitingDecisionPage';
import { UnknownOrdersPage } from './UnknownOrdersPage';

// EP-10e G1/G2 (A-96; docs/design/specs/60). Synthetic orders only.

const A1 = { requestId: 101, quoteRef: 'BG-7K2M9QXA', quoteVersion: 2, erpOrderRef: 'DN-DEMO-000171', since: '2026-11-28T09:05:00Z' };
const A2 = { requestId: 102, quoteRef: 'BG-4HPZ8RTE', quoteVersion: 1, erpOrderRef: 'DN-DEMO-000174', since: null };
const U1 = { requestId: 201, quoteRef: 'BG-3C8E4HPZ', quoteVersion: 1, externalRef: 'APAS-DEMO-7F2A91', since: '2026-11-29T07:02:00Z', reportedErpOrderRef: null };
const U2 = { requestId: 202, quoteRef: 'BG-9WXK2MNA', quoteVersion: 2, externalRef: 'APAS-DEMO-3C08E4', since: null, reportedErpOrderRef: 'DN-DEMO-000178' };

const AWAITING = 'GET /api/internal/orders/awaiting-decision';
const UNKNOWN = 'GET /api/internal/orders/unknown';

afterEach(() => { vi.unstubAllGlobals(); window.location.hash = ''; });

/** Answers the given lists in turn; the last one again after that. */
const lists = (...answers: unknown[][]): Handler => {
  let i = 0;
  return () => json(200, answers[Math.min(i++, answers.length - 1)]);
};

function setup(page: 'G1' | 'G2', routes: Record<string, Handler>) {
  const backend = fakeBackend(routes);
  const onUnauthenticated = vi.fn();
  const Page = page === 'G1' ? AwaitingDecisionPage : UnknownOrdersPage;
  const view = render(<ToastProvider><main><Page onUnauthenticated={onUnauthenticated} /></main></ToastProvider>);
  return { backend, onUnauthenticated, view, user: userEvent.setup() };
}

const reads = (backend: ReturnType<typeof fakeBackend>, route: string) =>
  backend.apiCalls().filter((c) => `${c.method} ${c.path}` === route).length;
const posts = (backend: ReturnType<typeof fakeBackend>) => backend.apiCalls().filter((c) => c.method === 'POST');

describe('G1 · Đơn chờ ghi quyết định duyệt', () => {
  it('lists the orders with only the fields of the API, reads once, and passes axe', async () => {
    const { backend, view } = setup('G1', { [AWAITING]: lists([A1, A2]) });
    expect(screen.getByText('Đang tải đơn chờ ghi quyết định')).toBeInTheDocument();

    const table = await screen.findByRole('table', { name: 'Đơn chờ ghi quyết định duyệt của nhóm bạn' });
    const rows = within(table).getAllByRole('row');
    expect(within(rows[1]!).getByText('BG-7K2M9QXA')).toBeInTheDocument();
    expect(within(rows[1]!).getByText('phiên bản 2')).toBeInTheDocument();
    expect(within(rows[1]!).getByText('DN-DEMO-000171')).toBeInTheDocument();
    expect(within(rows[2]!).getByText('—')).toBeInTheDocument();
    expect(within(table).queryByText('101')).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Ghi đã duyệt đơn DN-DEMO-000171' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Ghi đã từ chối đơn DN-DEMO-000174' })).toBeInTheDocument();
    expect(screen.queryByText('Hiển thị 50 đơn cũ nhất')).not.toBeInTheDocument();
    expect(reads(backend, AWAITING)).toBe(1);
    expect(await axeViolations(view.container)).toEqual([]);
  });

  it('shows the empty state and the cap notice at 50 rows', async () => {
    setup('G1', { [AWAITING]: lists([]) });
    expect(await screen.findByText('Chưa có đơn chờ ghi quyết định')).toBeInTheDocument();
    vi.unstubAllGlobals();
    document.body.innerHTML = '';
    const many = Array.from({ length: 50 }, (_, i) => ({ ...A1, requestId: i + 1, erpOrderRef: `DN-${i + 1}` }));
    setup('G1', { [AWAITING]: lists(many) });
    expect(await screen.findByText('Hiển thị 50 đơn cũ nhất')).toBeInTheDocument();
  });

  it('shows a read failure with the reference, and reads again only on "Tải lại"', async () => {
    const { backend, user } = setup('G1', { [AWAITING]: () => problem(500, 'INTERNAL') });
    expect(await screen.findByText('Không tải được danh sách')).toBeInTheDocument();
    expect(screen.getByText(/REQ-1A2B3C4D/)).toBeInTheDocument();
    backend.set(AWAITING, lists([A1]));
    await user.click(within(screen.getByText('Không tải được danh sách').closest('div')!.parentElement!).getByRole('button', { name: 'Tải lại' }));
    expect(await screen.findByText('DN-DEMO-000171')).toBeInTheDocument();
    expect(reads(backend, AWAITING)).toBe(2);
  });

  it('shows 403 as no access, and 401 ends the session', async () => {
    setup('G1', { [AWAITING]: () => problem(403, 'FORBIDDEN') });
    expect(await screen.findByText('Bạn không có quyền xem trang này')).toBeInTheDocument();
    expect(screen.queryByRole('table')).not.toBeInTheDocument();
    vi.unstubAllGlobals();
    document.body.innerHTML = '';
    const { onUnauthenticated } = setup('G1', { [AWAITING]: () => problem(401, 'UNAUTHENTICATED') });
    await waitFor(() => expect(onUnauthenticated).toHaveBeenCalled());
  });

  it('asks before recording; Hủy sends nothing', async () => {
    const { backend, user } = setup('G1', { [AWAITING]: lists([A1]) });
    await user.click(await screen.findByRole('button', { name: 'Ghi đã duyệt đơn DN-DEMO-000171' }));
    const dialog = screen.getByRole('alertdialog', { name: 'Ghi đơn DN-DEMO-000171 đã được duyệt trên ERP?' });
    expect(within(dialog).getByText(/không hoàn tác hay sửa được/)).toBeInTheDocument();
    expect(within(dialog).queryByRole('textbox')).not.toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: 'Hủy' }));
    expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument();
    expect(posts(backend)).toHaveLength(0);
  });

  it('records the decision, says so only after the answer, re-reads the list and moves focus to the next row', async () => {
    const { backend, user } = setup('G1', {
      [AWAITING]: lists([A1, A2], [A2]),
      'POST /api/internal/orders/101/staff-decision': () => json(200, { requestId: 101, status: 'STAFF_REJECTED' }),
    });
    await user.click(await screen.findByRole('button', { name: 'Ghi đã từ chối đơn DN-DEMO-000171' }));
    await user.click(within(screen.getByRole('alertdialog')).getByRole('button', { name: 'Ghi đã từ chối' }));

    expect(await screen.findByText('Đã ghi đơn bị từ chối')).toBeInTheDocument();
    await waitFor(() => expect(screen.queryByText('DN-DEMO-000171')).not.toBeInTheDocument());
    expect(JSON.parse(posts(backend)[0]!.body ?? '')).toEqual({ decision: 'REJECTED' });
    expect(reads(backend, AWAITING)).toBe(2);
    await waitFor(() => expect(screen.getByRole('button', { name: 'Ghi đã duyệt đơn DN-DEMO-000174' })).toHaveFocus());
  });

  it('locks the dialog while sending: no second send, no Esc', async () => {
    const { backend, user } = setup('G1', { [AWAITING]: lists([A1]), 'POST /api/internal/orders/101/staff-decision': hang });
    await user.click(await screen.findByRole('button', { name: 'Ghi đã duyệt đơn DN-DEMO-000171' }));
    const dialog = screen.getByRole('alertdialog');
    await user.click(within(dialog).getByRole('button', { name: 'Ghi đã duyệt' }));
    const busy = await within(dialog).findByRole('button', { name: /Đang ghi…/ });
    expect(busy).toBeDisabled();
    expect(within(dialog).getByRole('button', { name: 'Hủy' })).toBeDisabled();
    await user.keyboard('{Escape}');
    expect(screen.getByRole('alertdialog')).toBeInTheDocument();
    expect(posts(backend)).toHaveLength(1);
  });

  it('409: closes the dialog, warns, never resends; "Tải lại để kiểm tra" reads the list again', async () => {
    const { backend, user } = setup('G1', {
      [AWAITING]: lists([A1], []),
      'POST /api/internal/orders/101/staff-decision': () => problem(409, 'CONFLICT'),
    });
    await user.click(await screen.findByRole('button', { name: 'Ghi đã duyệt đơn DN-DEMO-000171' }));
    await user.click(within(screen.getByRole('alertdialog')).getByRole('button', { name: 'Ghi đã duyệt' }));

    expect(await screen.findByText('Đơn đã có người ghi hoặc trạng thái đã đổi')).toBeInTheDocument();
    expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument();
    await waitFor(() => expect(screen.getByRole('heading', { level: 1 })).toHaveFocus());
    expect(reads(backend, AWAITING)).toBe(1);
    await user.click(screen.getByRole('button', { name: 'Tải lại để kiểm tra' }));
    expect(await screen.findByText('Chưa có đơn chờ ghi quyết định')).toBeInTheDocument();
    expect(posts(backend)).toHaveLength(1);
  });

  it('404: says the order is no longer in the list', async () => {
    setup('G1', { [AWAITING]: lists([A1]), 'POST /api/internal/orders/101/staff-decision': () => problem(404, 'NOT_FOUND') });
    const user = userEvent.setup();
    await user.click(await screen.findByRole('button', { name: 'Ghi đã duyệt đơn DN-DEMO-000171' }));
    await user.click(within(screen.getByRole('alertdialog')).getByRole('button', { name: 'Ghi đã duyệt' }));
    expect(await screen.findByText('Đơn này không còn trong danh sách của bạn')).toBeInTheDocument();
  });

  it.each([
    ['a network failure', networkFailure as Handler],
    ['a server error', () => problem(503, 'UNAVAILABLE')],
    ['an answer for another status', () => json(200, { requestId: 101, status: 'STAFF_REJECTED' })],
  ])('an unknown outcome (%s) keeps the dialog, offers only a check, never resends', async (_name, write) => {
    const { backend, user } = setup('G1', { [AWAITING]: lists([A1], []), 'POST /api/internal/orders/101/staff-decision': write });
    await user.click(await screen.findByRole('button', { name: 'Ghi đã duyệt đơn DN-DEMO-000171' }));
    await user.click(within(screen.getByRole('alertdialog')).getByRole('button', { name: 'Ghi đã duyệt' }));

    const dialog = screen.getByRole('alertdialog');
    expect(await within(dialog).findByText('Chưa rõ đã ghi được chưa')).toBeInTheDocument();
    expect(within(dialog).queryByRole('button', { name: 'Ghi đã duyệt' })).not.toBeInTheDocument();
    expect(screen.queryByText('Đã ghi đơn được duyệt')).not.toBeInTheDocument();
    await waitFor(() => expect(within(dialog).getByRole('button', { name: 'Tải lại để kiểm tra' })).toHaveFocus());
    await user.click(within(dialog).getByRole('button', { name: 'Tải lại để kiểm tra' }));
    expect(await screen.findByText('Chưa có đơn chờ ghi quyết định')).toBeInTheDocument();
    expect(posts(backend)).toHaveLength(1);
  });

  it('a failed read after a write leaves focus on the heading, not on nothing', async () => {
    let n = 0;
    const { user } = setup('G1', {
      [AWAITING]: () => (n++ === 0 ? json(200, [A1, A2]) : problem(500, 'INTERNAL')),
      'POST /api/internal/orders/101/staff-decision': () => json(200, { requestId: 101, status: 'STAFF_APPROVED' }),
    });
    await user.click(await screen.findByRole('button', { name: 'Ghi đã duyệt đơn DN-DEMO-000171' }));
    await user.click(within(screen.getByRole('alertdialog')).getByRole('button', { name: 'Ghi đã duyệt' }));
    expect(await screen.findByText('Không tải được danh sách')).toBeInTheDocument();
    await waitFor(() => expect(screen.getByRole('heading', { level: 1 })).toHaveFocus());
  });

  it('a write that was never sent (CSRF read failed) may be tried again', async () => {
    const { backend, user } = setup('G1', {
      [AWAITING]: lists([A1]),
      'GET /api/auth/csrf': networkFailure,
    });
    await user.click(await screen.findByRole('button', { name: 'Ghi đã duyệt đơn DN-DEMO-000171' }));
    const dialog = screen.getByRole('alertdialog');
    await user.click(within(dialog).getByRole('button', { name: 'Ghi đã duyệt' }));
    expect(await within(dialog).findByText('Chưa ghi được')).toBeInTheDocument();
    expect(within(dialog).getByText(/Chưa có thay đổi nào được ghi/)).toBeInTheDocument();
    expect(within(dialog).getByRole('button', { name: 'Ghi đã duyệt' })).toBeEnabled();
    expect(posts(backend)).toHaveLength(0);
  });
});

describe('G2 · Đơn cần đối soát', () => {
  it('lists the orders, marks a reported ERP number, offers no resend, and passes axe', async () => {
    const { view } = setup('G2', { [UNKNOWN]: lists([U1, U2]) });
    const table = await screen.findByRole('table', { name: 'Đơn chưa rõ kết quả ERP của nhóm bạn' });
    expect(within(table).getByText('APAS-DEMO-7F2A91')).toBeInTheDocument();
    expect(within(table).getByText('ERP đã báo số đơn DN-DEMO-000178')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /tạo lại|thử lại|gửi lại/i })).not.toBeInTheDocument();
    expect(await axeViolations(view.container)).toEqual([]);
  });

  it('checks the form before sending', async () => {
    const { backend, user } = setup('G2', { [UNKNOWN]: lists([U1]) });
    await user.click(await screen.findByRole('button', { name: 'Ghi kết quả đối soát cho mã APAS-DEMO-7F2A91' }));
    const dialog = screen.getByRole('alertdialog', { name: 'Ghi kết quả đối soát cho mã APAS-DEMO-7F2A91' });
    const submit = within(dialog).getByRole('button', { name: 'Ghi kết quả đối soát' });

    await user.click(submit);
    expect(within(dialog).getByText('Chọn một kết quả trước khi ghi.')).toBeInTheDocument();
    const group = within(dialog).getByRole('radiogroup', { name: 'Kết quả trên ERP' });
    expect(group).toHaveAccessibleDescription('Chọn một kết quả trước khi ghi.');
    expect(group).toHaveAttribute('aria-invalid', 'true');
    await waitFor(() => expect(within(dialog).getByRole('radio', { name: 'Có trong ERP' })).toHaveFocus());

    await user.click(within(dialog).getByRole('radio', { name: 'Có trong ERP' }));
    await user.click(submit);
    expect(within(dialog).getByText('Nhập số đơn ERP khi chọn Có trong ERP.')).toBeInTheDocument();

    await user.type(within(dialog).getByRole('textbox', { name: /Số đơn ERP/ }), 'DN 000/176');
    await user.click(submit);
    expect(within(dialog).getByText('Số đơn chỉ gồm chữ không dấu, số và : _ . -, tối đa 64 ký tự.')).toBeInTheDocument();
    expect(within(dialog).getByRole('textbox', { name: /Số đơn ERP/ })).toHaveAttribute('aria-invalid', 'true');
    await waitFor(() => expect(within(dialog).getByRole('textbox', { name: /Số đơn ERP/ })).toHaveFocus());
    expect(posts(backend)).toHaveLength(0);
    expect(await axeViolations(dialog)).toEqual([]);
  });

  it('records CREATED with the number, links to G1 without opening it', async () => {
    const { backend, user } = setup('G2', {
      [UNKNOWN]: lists([U1], []),
      'POST /api/internal/orders/201/reconcile': () => json(200, { requestId: 201, status: 'RECONCILED_CREATED' }),
    });
    await user.click(await screen.findByRole('button', { name: 'Ghi kết quả đối soát cho mã APAS-DEMO-7F2A91' }));
    const dialog = screen.getByRole('alertdialog');
    await user.click(within(dialog).getByRole('radio', { name: 'Có trong ERP' }));
    await user.type(within(dialog).getByRole('textbox', { name: /Số đơn ERP/ }), ' DN-DEMO-000176 ');
    await user.click(within(dialog).getByRole('button', { name: 'Ghi kết quả đối soát' }));

    expect(await screen.findByText('Đã ghi đơn có trong ERP')).toBeInTheDocument();
    expect(JSON.parse(posts(backend)[0]!.body ?? '')).toEqual({ outcome: 'CREATED', erpOrderRef: 'DN-DEMO-000176' });
    expect(window.location.hash).toBe('');
    await user.click(screen.getByRole('button', { name: 'Xem Đơn chờ ghi duyệt' }));
    expect(window.location.hash).toBe('#/don-hang/cho-duyet');
  });

  it('records ABSENT without an ERP number field', async () => {
    const { backend, user } = setup('G2', {
      [UNKNOWN]: lists([U1], []),
      'POST /api/internal/orders/201/reconcile': () => json(200, { requestId: 201, status: 'RECONCILED_ABSENT' }),
    });
    await user.click(await screen.findByRole('button', { name: 'Ghi kết quả đối soát cho mã APAS-DEMO-7F2A91' }));
    const dialog = screen.getByRole('alertdialog');
    await user.click(within(dialog).getByRole('radio', { name: 'Không có trong ERP' }));
    expect(within(dialog).queryByRole('textbox')).not.toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: 'Ghi kết quả đối soát' }));
    expect(await screen.findByText('Đã ghi đơn không có trong ERP')).toBeInTheDocument();
    expect(JSON.parse(posts(backend)[0]!.body ?? '')).toEqual({ outcome: 'ABSENT' });
  });

  it('a reported ERP number is preselected and locked, and "Không có trong ERP" says why it is off', async () => {
    const { backend, user } = setup('G2', {
      [UNKNOWN]: lists([U2], []),
      'POST /api/internal/orders/202/reconcile': () => json(200, { requestId: 202, status: 'RECONCILED_CREATED' }),
    });
    await user.click(await screen.findByRole('button', { name: 'Ghi kết quả đối soát cho mã APAS-DEMO-3C08E4' }));
    const dialog = screen.getByRole('alertdialog');
    expect(within(dialog).getByRole('radio', { name: 'Có trong ERP' })).toBeChecked();
    const absent = within(dialog).getByRole('radio', { name: 'Không có trong ERP' });
    expect(absent).toBeDisabled();
    expect(absent).toHaveAccessibleDescription('Không chọn được: ERP đã báo số đơn cho mã tra cứu này.');
    const field = within(dialog).getByRole('textbox', { name: /Số đơn ERP/ });
    expect(field).toHaveValue('DN-DEMO-000178');
    expect(field).toHaveAttribute('readonly');
    await user.click(within(dialog).getByRole('button', { name: 'Ghi kết quả đối soát' }));
    expect(await screen.findByText('Đã ghi đơn có trong ERP')).toBeInTheDocument();
    expect(JSON.parse(posts(backend)[0]!.body ?? '')).toEqual({ outcome: 'CREATED', erpOrderRef: 'DN-DEMO-000178' });
  });

  it('400: says nothing was written and lets the user correct and send again', async () => {
    const { backend, user } = setup('G2', { [UNKNOWN]: lists([U1]), 'POST /api/internal/orders/201/reconcile': () => problem(400, 'VALIDATION') });
    await user.click(await screen.findByRole('button', { name: 'Ghi kết quả đối soát cho mã APAS-DEMO-7F2A91' }));
    const dialog = screen.getByRole('alertdialog');
    await user.click(within(dialog).getByRole('radio', { name: 'Không có trong ERP' }));
    await user.click(within(dialog).getByRole('button', { name: 'Ghi kết quả đối soát' }));
    expect(await within(dialog).findByText('Chưa ghi được kết quả đối soát')).toBeInTheDocument();
    expect(within(dialog).getByText(/REQ-1A2B3C4D/)).toBeInTheDocument();
    expect(within(dialog).getByRole('button', { name: 'Ghi kết quả đối soát' })).toBeEnabled();
    expect(posts(backend)).toHaveLength(1);
  });

  it('a timeout keeps the dialog with "Chưa rõ đã ghi được chưa"', async () => {
    const { backend, user } = setup('G2', { [UNKNOWN]: lists([U1]), 'POST /api/internal/orders/201/reconcile': networkFailure });
    await user.click(await screen.findByRole('button', { name: 'Ghi kết quả đối soát cho mã APAS-DEMO-7F2A91' }));
    const dialog = screen.getByRole('alertdialog');
    await user.click(within(dialog).getByRole('radio', { name: 'Không có trong ERP' }));
    await user.click(within(dialog).getByRole('button', { name: 'Ghi kết quả đối soát' }));
    expect(await within(dialog).findByText('Chưa rõ đã ghi được chưa')).toBeInTheDocument();
    expect(within(dialog).queryByRole('button', { name: 'Ghi kết quả đối soát' })).not.toBeInTheDocument();
    expect(posts(backend)).toHaveLength(1);
  });
});
