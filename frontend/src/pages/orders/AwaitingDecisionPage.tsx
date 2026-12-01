import { useEffect, useRef, useState } from 'react';
import { listAwaiting, recordDecision, type AwaitingOrder, type Decision } from '../../api/orders';
import { failureText, referenceText } from '../../app/texts';
import { useToast } from '../../app/toast';
import { Alert, Button, DataTable, Dialog } from '../../design-system';
import {
  CapNotice, classifyWriteError, headingOf, ListHeader, listFootnote, ListStates, QuoteCell, TimeCell, useOrderList, type WriteFailure,
  focusFailureButton,
} from './orderList';

// G1 · Đơn chờ ghi quyết định duyệt (EP-10e, UC-04; docs/design/specs/60 §G1, artboards G1-Awaiting, G1-Confirm).
// SALES approves or rejects the draft in the ERP and records here what was done (A-15, UX-10): the decision only, no
// note (A-43), final, no undo. APAS never reads the approval from the ERP and sends the customer nothing.

const VERB: Record<Decision, { button: string; icon: string; title: string; body: string }> = {
  APPROVED: { button: 'Ghi đã duyệt', icon: 'circle-check', title: 'đã được duyệt trên ERP?',
    body: 'Chỉ ghi khi bạn đã duyệt đơn này trên ERP. Sau khi ghi, không hoàn tác hay sửa được.' },
  REJECTED: { button: 'Ghi đã từ chối', icon: 'circle-x', title: 'đã bị từ chối trên ERP?',
    body: 'Chỉ ghi khi bạn đã từ chối đơn này trên ERP. Sau khi ghi, không hoàn tác hay sửa được. Khách không nhận được tin nhắn nào từ thao tác này.' },
};

interface Pending { order: AwaitingOrder; decision: Decision; index: number }

export function AwaitingDecisionPage({ onUnauthenticated }: { onUnauthenticated: () => void }) {
  const { load, setLoad, reload, mounted } = useOrderList(listAwaiting, onUnauthenticated);
  const toast = useToast();
  const header = useRef<HTMLDivElement>(null);
  const table = useRef<HTMLDivElement>(null);
  const [pending, setPending] = useState<Pending | null>(null);
  const [sending, setSending] = useState(false);
  const [failure, setFailure] = useState<WriteFailure | null>(null);
  /** After a write, focus goes to the row now at this position, or the heading (specs/60 §G1). */
  const focusAfterReload = useRef<number | null>(null);
  /** Set when a dialog closes on 404/409: the heading takes focus once the dialog has returned it (it restores focus on unmount). */
  const focusHeading = useRef(false);
  useEffect(() => {
    if (pending === null && focusHeading.current) { focusHeading.current = false; headingOf(header)?.focus(); }
  }, [pending]);

  useEffect(() => {
    if (load.phase !== 'ready' || load.refreshing || focusAfterReload.current === null) return;
    const index = focusAfterReload.current;
    focusAfterReload.current = null;
    const buttons = table.current?.querySelectorAll<HTMLButtonElement>('button[data-first-action]');
    const target = buttons && buttons.length > 0 ? buttons[Math.min(index, buttons.length - 1)] : headingOf(header);
    target?.focus();
  }, [load]);

  const close = () => { setPending(null); setFailure(null); };
  const reloadThenFocus = (index: number) => {
    focusAfterReload.current = index;
    void reload().then((items) => {
      // A failed read leaves no focus target: forget the index, focus the heading (UX review M3).
      if (items === null && focusAfterReload.current === index) { focusAfterReload.current = null; headingOf(header)?.focus(); }
    });
  };

  async function confirm() {
    if (!pending || sending) return;
    setSending(true);
    setFailure(null);
    let outcome: ReturnType<typeof classifyWriteError>;
    try {
      await recordDecision(pending.order.requestId, pending.decision);
      outcome = 'done';
    } catch (error) {
      outcome = classifyWriteError(error);
    }
    if (!mounted.current) return;
    setSending(false);
    const { index, decision } = pending;
    switch (outcome) {
      case 'unauthenticated': onUnauthenticated(); return;
      case 'forbidden': close(); setLoad({ phase: 'forbidden' }); return;
      case 'done':
        close();
        toast.show(decision === 'APPROVED' ? 'decision-approved' : 'decision-rejected');
        reloadThenFocus(index);
        return;
      case 'gone': focusHeading.current = true; close(); toast.show('order-gone', () => reloadThenFocus(index)); return;
      case 'conflict': focusHeading.current = true; close(); toast.show('order-conflict', () => reloadThenFocus(index)); return;
      default:
        setFailure(outcome);
        if (outcome.kind === 'unknown') setTimeout(focusFailureButton, 0);
    }
  }

  const refreshing = load.phase === 'loading' || (load.phase === 'ready' && load.refreshing);
  const verb = pending ? VERB[pending.decision] : null;
  return (
    <>
      <ListHeader headerRef={header} title="Đơn chờ ghi quyết định duyệt" refreshing={refreshing} onReload={() => void reload()}
        description="Đơn nháp đã có trên ERP của khách nhóm bạn, cũ nhất ở trên." />

      {load.phase !== 'forbidden' && load.phase !== 'failed' && (
        <Alert tone="info" icon="info" title="Bạn duyệt hoặc từ chối đơn trên ERP, rồi ghi lại kết quả ở đây">
          Tìm đơn trên ERP bằng số đơn ERP. Ghi lại chỉ cập nhật trạng thái báo giá, không gửi tin cho khách và không sửa được sau khi ghi.
        </Alert>
      )}

      <ListStates load={load} icon="clipboard-list" loadingLabel="Đang tải đơn chờ ghi quyết định" onReload={() => void reload()}
        emptyTitle="Chưa có đơn chờ ghi quyết định" emptyDescription="Khi ERP tạo đơn nháp cho khách nhóm bạn, đơn sẽ hiện ở đây." />

      {load.phase === 'ready' && load.items.length > 0 && (
        <>
          <CapNotice count={load.items.length} />
          <div ref={table} className="ap-scroll-x" aria-busy={load.refreshing || undefined}>
            <DataTable caption="Đơn chờ ghi quyết định duyệt của nhóm bạn" rowKey="requestId" rows={load.items} stickyHeader={false}
              style={{ minWidth: 760 }} columns={[
                { key: 'quote', header: 'Báo giá', render: (o: AwaitingOrder) => <QuoteCell quoteRef={o.quoteRef} version={o.quoteVersion} /> },
                { key: 'erp', header: 'Số đơn ERP', render: (o: AwaitingOrder) => <span className="ap-code">{o.erpOrderRef}</span> },
                { key: 'since', header: 'ERP tạo lúc', render: (o: AwaitingOrder) => <TimeCell value={o.since} /> },
                { key: 'action', header: 'Ghi quyết định', align: 'right', render: (o: AwaitingOrder) => {
                  const index = load.items.indexOf(o);
                  return (
                    <div style={{ display: 'flex', flexWrap: 'wrap', justifyContent: 'flex-end', gap: 'var(--space-2)' }}>
                      {(['APPROVED', 'REJECTED'] as const).map((d) => (
                        <Button key={d} size="sm" variant="secondary" iconLeft={VERB[d].icon}
                          data-first-action={d === 'APPROVED' ? '' : undefined} aria-label={`${VERB[d].button} đơn ${o.erpOrderRef}`}
                          onClick={() => { setFailure(null); setPending({ order: o, decision: d, index }); }}>
                          {VERB[d].button}
                        </Button>
                      ))}
                    </div>
                  );
                } },
              ]} />
          </div>
        </>
      )}
      {load.phase === 'ready' && <p style={{ margin: 0, font: 'var(--type-caption)', color: 'var(--text-secondary)' }}>{listFootnote}</p>}

      {pending && verb && (
        <Dialog open tone="warning" title={`Ghi đơn ${pending.order.erpOrderRef} ${verb.title}`} description={verb.body}
          // No closing (Esc, scrim, ×) while the write is on its way (specs/60 §G1).
          onClose={sending ? undefined : close}
          footer={failure?.kind === 'unknown' ? (
            <>
              <Button variant="secondary" onClick={close}>Đóng</Button>
              <Button variant="primary" iconLeft="refresh-cw" data-failure-focus="" onClick={() => { const i = pending.index; close(); reloadThenFocus(i); }}>Tải lại để kiểm tra</Button>
            </>
          ) : (
            <>
              <Button variant="secondary" disabled={sending} onClick={close}>Hủy</Button>
              {/* Primary, not danger: this records what was done in the ERP, it deletes nothing (FE-UI-D36). */}
              <Button variant="primary" iconLeft={verb.icon} loading={sending} onClick={() => void confirm()}>
                {sending ? 'Đang ghi…' : verb.button}
              </Button>
            </>
          )}>
          <dl style={{ margin: 0, background: 'var(--bg-nested)', borderRadius: 'var(--radius-md)', padding: 'var(--space-3) var(--space-4)',
            display: 'grid', gridTemplateColumns: 'repeat(2, minmax(0, 1fr))', gap: 'var(--space-2) var(--space-4)', font: 'var(--type-body)' }}>
            <div><dt style={{ font: 'var(--type-caption)', color: 'var(--text-secondary)' }}>Báo giá</dt>
              <dd style={{ margin: 0 }}><span className="ap-code">{pending.order.quoteRef}</span> · phiên bản {pending.order.quoteVersion}</dd></div>
            <div><dt style={{ font: 'var(--type-caption)', color: 'var(--text-secondary)' }}>Số đơn ERP</dt>
              <dd style={{ margin: 0 }}><span className="ap-code">{pending.order.erpOrderRef}</span></dd></div>
          </dl>
          {failure && <WriteFailureNotice failure={failure} />}
        </Dialog>
      )}
    </>
  );
}

/** Inside the dialog (G-States): unknown outcome, or nothing written. Never resends by itself. */
export function WriteFailureNotice({ failure, notWrittenTitle = 'Chưa ghi được' }: { failure: WriteFailure; notWrittenTitle?: string }) {
  const reference = referenceText(failure.error);
  if (failure.kind === 'unknown') {
    return (
      <Alert tone="warning" icon="timer-off" title="Chưa rõ đã ghi được chưa" style={{ marginTop: 'var(--space-4)' }}>
        Chưa nhận được phản hồi. Đừng ghi lại ngay: tải lại danh sách để kiểm tra trước.{reference ? ` ${reference}` : ''}
      </Alert>
    );
  }
  return (
    <Alert tone="error" icon="circle-alert" title={notWrittenTitle} style={{ marginTop: 'var(--space-4)' }}>
      {failureText(failure.error)} Chưa có thay đổi nào được ghi.{reference ? ` ${reference}` : ''}
    </Alert>
  );
}
