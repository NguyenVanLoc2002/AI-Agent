import { useCallback, useEffect, useRef, useState, type ReactNode, type RefObject } from 'react';
import { ApiError } from '../../api/client';
import { MAX_ROWS } from '../../api/orders';
import { PageState } from '../../app/PageState';
import { formatDateTime } from '../../app/texts';
import { Alert, Button, PageHeader } from '../../design-system';

// Shared parts of the two staff order screens G1 and G2 (EP-10e, docs/design/specs/60). The backend audits every list
// read (STAFF_LIST_READ, A-52): a list is read on entry, after a write and on "Tải lại" only, never on a timer
// (FE-UI-D31, D34).

export type ListLoad<T> =
  | { phase: 'loading' }
  | { phase: 'ready'; items: T[]; refreshing: boolean }
  | { phase: 'failed'; error: unknown }
  | { phase: 'forbidden' };

export function useOrderList<T>(read: () => Promise<T[]>, onUnauthenticated: () => void) {
  const [load, setLoad] = useState<ListLoad<T>>({ phase: 'loading' });
  const mounted = useRef(true);
  useEffect(() => {
    mounted.current = true;
    return () => { mounted.current = false; };
  }, []);

  /** Reads the list; answers the rows read, or null when the read failed. */
  const reload = useCallback(async (): Promise<T[] | null> => {
    // A toast button can outlive the page (ToastProvider is above it): no audited read for a page no longer shown.
    if (!mounted.current) return null;
    // Rows on screen stay while the list is read again; the skeleton is for the first read only.
    setLoad((current) => (current.phase === 'ready' ? { ...current, refreshing: true } : { phase: 'loading' }));
    try {
      const items = await read();
      if (mounted.current) setLoad({ phase: 'ready', items, refreshing: false });
      return items;
    } catch (error) {
      if (!mounted.current) return null;
      if (error instanceof ApiError && error.unauthenticated) { onUnauthenticated(); return null; }
      if (error instanceof ApiError && error.forbidden) { setLoad({ phase: 'forbidden' }); return null; }
      setLoad({ phase: 'failed', error });
      return null;
    }
  }, [read, onUnauthenticated]);

  useEffect(() => { void reload(); }, [reload]);
  return { load, setLoad, reload, mounted };
}

/** The page heading (PageHeader's h1), focusable for focus moves after a write. */
export function headingOf(header: RefObject<HTMLDivElement | null>): HTMLElement | null {
  const h1 = header.current?.querySelector('h1') ?? null;
  h1?.setAttribute('tabindex', '-1');
  return h1;
}

export function ListHeader({ headerRef, title, description, refreshing, onReload }: {
  headerRef: RefObject<HTMLDivElement | null>; title: string; description: string; refreshing: boolean; onReload: () => void;
}) {
  return (
    <div ref={headerRef} style={{ display: 'flex', alignItems: 'flex-end', justifyContent: 'space-between', gap: 'var(--space-4)', flexWrap: 'wrap' }}>
      <PageHeader title={title} description={description} style={{ flex: '1 1 320px' }} />
      <Button variant="secondary" iconLeft="refresh-cw" loading={refreshing} onClick={onReload}>Tải lại</Button>
    </div>
  );
}

/** Loading, forbidden, read failure and empty states of G-States; null when there are rows to show. */
export function ListStates<T>({ load, icon, loadingLabel, emptyTitle, emptyDescription, onReload }: {
  load: ListLoad<T>; icon: string; loadingLabel: string; emptyTitle: string; emptyDescription: string; onReload: () => void;
}): ReactNode {
  const reloadButton = <Button variant="secondary" size="sm" iconLeft="refresh-cw" onClick={onReload}>Tải lại</Button>;
  if (load.phase === 'loading') return <PageState kind="loading" loadingLabel={loadingLabel} />;
  if (load.phase === 'forbidden') return <PageState kind="forbidden" />;
  if (load.phase === 'failed') {
    const timeout = load.error instanceof ApiError && load.error.kind === 'timeout';
    return timeout
      ? <PageState kind="timeout" error={load.error} description="Chưa nhận được danh sách. Vui lòng tải lại." action={reloadButton} />
      : <PageState kind="error" error={load.error} title="Không tải được danh sách" description="Vui lòng tải lại." action={reloadButton} />;
  }
  if (load.items.length === 0) return <PageState kind="empty" icon={icon} title={emptyTitle} description={emptyDescription} action={reloadButton} />;
  return null;
}

/** "Hiển thị 50 đơn cũ nhất" when the backend cap is reached (G-States). */
export function CapNotice({ count }: { count: number }) {
  if (count < MAX_ROWS) return null;
  return (
    <Alert tone="info" icon="info" title={`Hiển thị ${MAX_ROWS} đơn cũ nhất`}>
      Ghi xong một số đơn rồi bấm Tải lại để xem các đơn tiếp theo.
    </Alert>
  );
}

export function QuoteCell({ quoteRef, version }: { quoteRef: string; version: number }) {
  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: 'var(--space-0-5)' }}>
      <span className="ap-code">{quoteRef}</span>
      <span style={{ font: 'var(--type-caption)', color: 'var(--text-secondary)' }}>phiên bản {version}</span>
    </div>
  );
}

export function TimeCell({ value }: { value: Date | null }) {
  return <span style={{ fontVariantNumeric: 'tabular-nums', color: 'var(--text-body)' }}>{value ? formatDateTime(value) : '—'}</span>;
}

export const listFootnote = 'Chỉ hiện đơn của khách nhóm bạn. Danh sách không tự làm mới: bấm Tải lại để xem đơn mới.';

/** How a write ended, for the dialog (FE-UI-D37). */
export type WriteFailure =
  /** Not sent, or refused without a change (400): the dialog stays and may send again. */
  | { kind: 'not-written'; error: unknown }
  /** Network, timeout, 5xx or an unreadable answer: the dialog stays, offers only "Tải lại để kiểm tra". */
  | { kind: 'unknown'; error: unknown };

export type WriteOutcome = 'done' | 'gone' | 'conflict' | 'forbidden' | 'unauthenticated' | WriteFailure;

/** Marks the button that takes focus when the dialog's footer changes after an unknown outcome (UX review M2). */
export function focusFailureButton(): void {
  document.querySelector<HTMLElement>('[data-failure-focus]')?.focus();
}

export function classifyWriteError(error: unknown): WriteOutcome {
  if (error instanceof ApiError) {
    if (error.unauthenticated) return 'unauthenticated';
    if (error.forbidden) return 'forbidden';
    if (error.kind === 'http' && error.status === 404) return 'gone';
    if (error.kind === 'http' && error.status === 409) return 'conflict';
    if (!error.sent || (error.kind === 'http' && error.status === 400)) return { kind: 'not-written', error };
  }
  return { kind: 'unknown', error };
}
