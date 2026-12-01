import { useEffect, useId, useRef, useState, type ChangeEvent } from 'react';
import { ApiError } from '../../api/client';
import { ERP_REF, listUnknown, recordReconciliation, type Finding, type UnknownOrder } from '../../api/orders';
import { referenceText } from '../../app/texts';
import { useToast } from '../../app/toast';
import { Alert, Badge, Button, DataTable, Dialog, IconButton, Input, Radio } from '../../design-system';
import { WriteFailureNotice } from './AwaitingDecisionPage';
import {
  CapNotice, classifyWriteError, headingOf, ListHeader, listFootnote, ListStates, QuoteCell, TimeCell, useOrderList, type WriteFailure,
  focusFailureButton,
} from './orderList';

// G2 · Đơn chưa rõ kết quả ERP, đối soát (EP-10e, UC-04, ADR-009; docs/design/specs/60 §G2, artboards G2-Unknown,
// G2-Reconcile). SALES looks the order up in the ERP by its reference and records whether it exists. Nothing here ever
// sends the order to the ERP again: no create, retry or resend (UX-08). An order found in the ERP moves to G1.

/** Where G1 lives (routes.ts); the toast after a CREATED finding links there without opening it (specs/60 §G2). */
const G1_HASH = '#/don-hang/cho-duyet';

const OPTIONS = {
  CREATED: { value: 'CREATED', label: 'Có trong ERP', description: 'Nhập số đơn ERP đã cấp cho đơn này.' },
  ABSENT: { value: 'ABSENT', label: 'Không có trong ERP', description: 'ERP không có đơn nào với mã tra cứu này.' },
};

interface Pending { order: UnknownOrder; index: number }

export function UnknownOrdersPage({ onUnauthenticated }: { onUnauthenticated: () => void }) {
  const { load, setLoad, reload, mounted } = useOrderList(listUnknown, onUnauthenticated);
  const toast = useToast();
  const header = useRef<HTMLDivElement>(null);
  const table = useRef<HTMLDivElement>(null);
  const [pending, setPending] = useState<Pending | null>(null);
  const [copied, setCopied] = useState('');
  const focusAfterReload = useRef<number | null>(null);
  /** Set when a dialog closes on 404/409: the heading takes focus once the dialog has returned it (it restores focus on unmount). */
  const focusHeading = useRef(false);
  useEffect(() => {
    if (pending === null && focusHeading.current) { focusHeading.current = false; headingOf(header)?.focus(); }
  }, [pending]);
  const canCopy = typeof navigator !== 'undefined' && typeof navigator.clipboard?.writeText === 'function';

  useEffect(() => {
    if (load.phase !== 'ready' || load.refreshing || focusAfterReload.current === null) return;
    const index = focusAfterReload.current;
    focusAfterReload.current = null;
    const buttons = table.current?.querySelectorAll<HTMLButtonElement>('button[data-reconcile]');
    const target = buttons && buttons.length > 0 ? buttons[Math.min(index, buttons.length - 1)] : headingOf(header);
    target?.focus();
  }, [load]);

  const reloadThenFocus = (index: number) => {
    focusAfterReload.current = index;
    void reload().then((items) => {
      // A failed read leaves no focus target: forget the index, focus the heading (UX review M3).
      if (items === null && focusAfterReload.current === index) { focusAfterReload.current = null; headingOf(header)?.focus(); }
    });
  };

  async function copy(ref: string) {
    try {
      await navigator.clipboard.writeText(ref);
      // Cleared first, so the same text is announced again on a second copy (UX review L7).
      if (mounted.current) { setCopied(''); setTimeout(() => { if (mounted.current) setCopied(`Đã sao chép mã tra cứu ${ref}.`); }, 50); }
    } catch {
      if (mounted.current) setCopied('Chưa sao chép được. Vui lòng chọn và sao chép mã bằng tay.');
    }
  }

  const refreshing = load.phase === 'loading' || (load.phase === 'ready' && load.refreshing);
  return (
    <>
      <ListHeader headerRef={header} title="Đơn cần đối soát" refreshing={refreshing} onReload={() => void reload()}
        description="Đơn đã gửi sang ERP nhưng chưa nhận được kết quả, cũ nhất ở trên." />

      {load.phase !== 'forbidden' && load.phase !== 'failed' && (
        <Alert tone="info" icon="info" title="Tra đơn trên ERP bằng mã tra cứu, rồi ghi lại đơn có hay không có">
          Màn hình này không gửi lại đơn sang ERP. Đơn có trong ERP sẽ chuyển sang danh sách Đơn chờ ghi duyệt.
        </Alert>
      )}

      <ListStates load={load} icon="circle-pause" loadingLabel="Đang tải đơn cần đối soát" onReload={() => void reload()}
        emptyTitle="Chưa có đơn cần đối soát" emptyDescription="Đơn gửi sang ERP mà chưa rõ kết quả sẽ hiện ở đây." />

      {load.phase === 'ready' && load.items.length > 0 && (
        <>
          <CapNotice count={load.items.length} />
          <div ref={table} className="ap-scroll-x" aria-busy={load.refreshing || undefined}>
            <DataTable caption="Đơn chưa rõ kết quả ERP của nhóm bạn" rowKey="requestId" rows={load.items} stickyHeader={false}
              style={{ minWidth: 760 }} columns={[
                { key: 'quote', header: 'Báo giá', render: (o: UnknownOrder) => <QuoteCell quoteRef={o.quoteRef} version={o.quoteVersion} /> },
                { key: 'ref', header: 'Mã tra cứu ERP', wrap: true, render: (o: UnknownOrder) => (
                  <div style={{ display: 'flex', flexDirection: 'column', gap: 'var(--space-1)' }}>
                    <div style={{ display: 'flex', alignItems: 'center', gap: 'var(--space-1)' }}>
                      <span className="ap-code">{o.externalRef}</span>
                      {canCopy && <IconButton icon="copy" size="sm" label={`Sao chép mã tra cứu ${o.externalRef}`} onClick={() => void copy(o.externalRef)} />}
                    </div>
                    {o.reportedErpOrderRef && (
                      <Badge tone="info" size="sm" icon="info">ERP đã báo số đơn {o.reportedErpOrderRef}</Badge>
                    )}
                  </div>
                ) },
                { key: 'since', header: 'Chưa rõ từ', render: (o: UnknownOrder) => <TimeCell value={o.since} /> },
                { key: 'action', header: 'Thao tác', align: 'right', render: (o: UnknownOrder) => (
                  <Button size="sm" variant="secondary" iconLeft="square-check" data-reconcile=""
                    aria-label={`Ghi kết quả đối soát cho mã ${o.externalRef}`}
                    onClick={() => setPending({ order: o, index: load.items.indexOf(o) })}>
                    Ghi kết quả đối soát
                  </Button>
                ) },
              ]} />
          </div>
        </>
      )}
      {load.phase === 'ready' && <p style={{ margin: 0, font: 'var(--type-caption)', color: 'var(--text-secondary)' }}>{listFootnote}</p>}
      <p role="status" className="ap-visually-hidden">{copied}</p>

      {pending && (
        <ReconcileDialog key={pending.order.requestId} order={pending.order} mounted={mounted}
          onCancel={() => setPending(null)}
          onUnauthenticated={onUnauthenticated}
          onForbidden={() => { setPending(null); setLoad({ phase: 'forbidden' }); }}
          onDone={(finding) => {
            const i = pending.index;
            setPending(null);
            if (finding === 'CREATED') toast.show('reconciled-created', () => { window.location.hash = G1_HASH; });
            else toast.show('reconciled-absent');
            reloadThenFocus(i);
          }}
          onStale={(which) => {
            const i = pending.index;
            focusHeading.current = true;
            setPending(null);
            toast.show(which === 'gone' ? 'order-gone' : 'order-conflict', () => reloadThenFocus(i));
          }}
          onCheck={() => { const i = pending.index; setPending(null); reloadThenFocus(i); }} />
      )}
    </>
  );
}

function ReconcileDialog({ order, mounted, onCancel, onUnauthenticated, onForbidden, onDone, onStale, onCheck }: {
  order: UnknownOrder;
  mounted: { current: boolean };
  onCancel: () => void;
  onUnauthenticated: () => void;
  onForbidden: () => void;
  onDone: (finding: Finding) => void;
  onStale: (which: 'gone' | 'conflict') => void;
  onCheck: () => void;
}) {
  const reported = order.reportedErpOrderRef;
  // FE-UI-D32: a number the ERP reported is preselected and locked; only CREATED with it is accepted.
  const [finding, setFinding] = useState<Finding | null>(reported ? 'CREATED' : null);
  const [ref, setRef] = useState(reported ?? '');
  const [tried, setTried] = useState(false);
  const [sending, setSending] = useState(false);
  const [failure, setFailure] = useState<WriteFailure | null>(null);
  const groupError = useId();
  const legendId = useId();

  const trimmed = ref.trim();
  const findingError = tried && finding === null ? 'Chọn một kết quả trước khi ghi.' : undefined;
  const refError = !tried || finding !== 'CREATED' ? undefined
    : trimmed === '' ? 'Nhập số đơn ERP khi chọn Có trong ERP.'
    : !ERP_REF.test(trimmed) ? 'Số đơn chỉ gồm chữ không dấu, số và : _ . -, tối đa 64 ký tự.' : undefined;

  async function submit() {
    if (sending) return;
    setTried(true);
    if (finding === null || (finding === 'CREATED' && !ERP_REF.test(trimmed))) {
      // Focus the first invalid control once its message is rendered (UX review L5).
      setTimeout(() => {
        const target = finding === null
          ? document.querySelector<HTMLInputElement>(`input[name="outcome-${order.requestId}"]:not(:disabled)`)
          : document.querySelector<HTMLInputElement>('input[aria-invalid="true"]');
        target?.focus();
      }, 0);
      return;
    }
    setSending(true);
    setFailure(null);
    let outcome: ReturnType<typeof classifyWriteError>;
    try {
      // FE-UI-D38: ABSENT sends no ERP number.
      await recordReconciliation(order.requestId, finding, finding === 'CREATED' ? trimmed : null);
      outcome = 'done';
    } catch (error) {
      outcome = classifyWriteError(error);
    }
    if (!mounted.current) return;
    setSending(false);
    switch (outcome) {
      case 'unauthenticated': onUnauthenticated(); return;
      case 'forbidden': onForbidden(); return;
      case 'done': onDone(finding); return;
      case 'gone': onStale('gone'); return;
      case 'conflict': onStale('conflict'); return;
      default:
        setFailure(outcome);
        if (outcome.kind === 'unknown') setTimeout(focusFailureButton, 0);
    }
  }

  const options = [
    OPTIONS.CREATED,
    reported ? { ...OPTIONS.ABSENT, description: 'Không chọn được: ERP đã báo số đơn cho mã tra cứu này.', disabled: true } : OPTIONS.ABSENT,
  ];
  const badRequest = failure?.kind === 'not-written' && failure.error instanceof ApiError && failure.error.status === 400;
  return (
    <Dialog open tone="warning" title={`Ghi kết quả đối soát cho mã ${order.externalRef}`} width={520}
      description={reported
        ? 'ERP đã báo số đơn sau khi quá hạn chờ. Kiểm tra số đơn này trên ERP trước khi ghi. Sau khi ghi, không sửa được.'
        : 'Tra trên ERP bằng mã tra cứu này, rồi chọn kết quả bạn thấy. Sau khi ghi, không sửa được.'}
      onClose={sending ? undefined : onCancel}
      footer={failure?.kind === 'unknown' ? (
        <>
          <Button variant="secondary" onClick={onCancel}>Đóng</Button>
          <Button variant="primary" iconLeft="refresh-cw" data-failure-focus="" onClick={onCheck}>Tải lại để kiểm tra</Button>
        </>
      ) : (
        <>
          <Button variant="secondary" disabled={sending} onClick={onCancel}>Hủy</Button>
          <Button variant="primary" iconLeft="square-check" loading={sending} onClick={() => void submit()}>
            {sending ? 'Đang ghi…' : 'Ghi kết quả đối soát'}
          </Button>
        </>
      )}>
      <div style={{ display: 'flex', flexDirection: 'column', gap: 'var(--space-4)' }}>
        <p style={{ margin: 0, font: 'var(--type-body)', color: 'var(--text-secondary)' }}>
          Báo giá <span className="ap-code" style={{ color: 'var(--text-primary)' }}>{order.quoteRef}</span> · phiên bản {order.quoteVersion}
        </p>
        <fieldset style={{ margin: 0, padding: 0, border: 0, display: 'flex', flexDirection: 'column', gap: 'var(--space-2)' }}>
          <legend id={legendId} style={{ font: 'var(--type-label)', padding: 0, marginBottom: 'var(--space-2)' }}>Kết quả trên ERP</legend>
          <Radio name={`outcome-${order.requestId}`} options={options} value={finding ?? undefined} disabled={sending}
            aria-labelledby={legendId} aria-invalid={findingError ? true : undefined}
            aria-describedby={findingError ? groupError : undefined}
            onChange={(v) => { if (!reported) setFinding(v as Finding); }} />
          {findingError && (
            <p id={groupError} role="alert" style={{ margin: 0, font: 'var(--type-caption)', color: 'var(--status-error-fg)' }}>{findingError}</p>
          )}
        </fieldset>
        {finding === 'CREATED' && (reported
          ? <Input label="Số đơn ERP" mono value={reported} restricted restrictedReason="Số đơn do ERP báo về, không sửa được" />
          : <Input label="Số đơn ERP" mono required value={ref} maxLength={64} disabled={sending} autoComplete="off" spellCheck={false}
              helper="Tối đa 64 ký tự: chữ không dấu, số và : _ . -" error={refError}
              onChange={(e: ChangeEvent<HTMLInputElement>) => setRef(e.target.value)} />)}
        {failure && (badRequest
          ? (
            <Alert tone="error" icon="circle-alert" title="Chưa ghi được kết quả đối soát">
              Số đơn ERP hoặc kết quả chưa đúng quy tắc. Kiểm tra lại ô Số đơn ERP.{referenceText(failure.error) ? ` ${referenceText(failure.error)}` : ''}
            </Alert>
          )
          : <WriteFailureNotice failure={failure} notWrittenTitle="Chưa ghi được kết quả đối soát" />)}
      </div>
    </Dialog>
  );
}
