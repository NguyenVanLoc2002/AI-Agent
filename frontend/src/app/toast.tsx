import { createContext, useCallback, useContext, useMemo, useRef, useState, type ReactNode } from 'react';
import { Button, Toast, ToastViewport } from '../design-system';
import { failureText, referenceText } from './texts';

// FE-UI-P2 (P2-T07, SH-08). Toasts take only fixed text: an entry of TOAST_TEXT, or a failure whose text is the
// fixed failureText() plus the "REQ-…" reference of the server trace ID. There is no way to pass free text, so an
// exception message, a response body or business data cannot reach a toast (A-80 review security L2).
// Every toast stays until closed: the artboards show a close button and no timer, and no time limit means no WCAG 2.2.1
// issue. Auto-close for success toasts is left for when the first success entry exists (with a pause on hover and
// focus). "Đã …" only after the backend confirmed (writing.md).

type Tone = 'success' | 'info' | 'warning' | 'error';

/**
 * `actionLabel`: fixed text of the toast's one button; the page passes what the button does (EP-10e: "Tải lại", a link to G1).
 * The label is still never free text.
 */
interface ToastText { tone: Tone; title: string; description?: string; actionLabel?: string }

/** Copy from the approved artboards (F6-StaffStates: 409 conflicts are warning toasts). Pages add theirs here. */
export const TOAST_TEXT = {
  'claimed-by-other': { tone: 'warning', title: 'Yêu cầu đã có người nhận', description: 'Một nhân viên khác vừa nhận yêu cầu này. Danh sách đã được tải lại.' },
  'conversation-busy': { tone: 'warning', title: 'Cuộc trò chuyện đang bận', description: 'Một thao tác khác đang chạy. Vui lòng thử lại sau vài giây.' },
  // EP-10e G1/G2 (docs/design/specs/60 G-States, FE-UI-D37). No ERP number or quote ref in a toast: fixed text only (D16, FE-UI-D40).
  'order-gone': { tone: 'warning', title: 'Đơn này không còn trong danh sách của bạn', description: 'Đơn đã được xử lý hoặc không thuộc nhóm bạn. Chưa có thay đổi nào được ghi.', actionLabel: 'Tải lại' },
  'order-conflict': { tone: 'warning', title: 'Đơn đã có người ghi hoặc trạng thái đã đổi', description: 'Lần ghi này không được lưu. Tải lại để xem trạng thái mới nhất.', actionLabel: 'Tải lại để kiểm tra' },
  'decision-approved': { tone: 'success', title: 'Đã ghi đơn được duyệt', description: 'Đơn đã rời danh sách. Khách không nhận được tin nhắn nào từ thao tác này.' },
  'decision-rejected': { tone: 'success', title: 'Đã ghi đơn bị từ chối', description: 'Đơn đã rời danh sách. Khách không nhận được tin nhắn nào từ thao tác này.' },
  'reconciled-created': { tone: 'success', title: 'Đã ghi đơn có trong ERP', description: 'Đơn đã chuyển sang Đơn chờ ghi duyệt.', actionLabel: 'Xem Đơn chờ ghi duyệt' },
  'reconciled-absent': { tone: 'success', title: 'Đã ghi đơn không có trong ERP', description: 'Đơn đã rời danh sách.' },
} as const satisfies Record<string, ToastText>;

export type ToastId = keyof typeof TOAST_TEXT;

const MAX_TOASTS = 3;

interface Item extends ToastText { key: number; onAction?: () => void }

interface ToastApi {
  /** `onAction` runs the toast's fixed button (`actionLabel`); the toast closes first. */
  show: (id: ToastId, onAction?: () => void) => void;
  /** An error toast for a failed action: fixed text by kind of failure, plus the reference code. */
  failure: (error: unknown) => void;
}

const ToastContext = createContext<ToastApi | null>(null);

export function useToast(): ToastApi {
  const api = useContext(ToastContext);
  if (!api) throw new Error('useToast outside ToastProvider');
  return api;
}

export function ToastProvider({ children }: { children: ReactNode }) {
  const [items, setItems] = useState<Item[]>([]);
  const next = useRef(1);
  const push = useCallback((text: ToastText & { onAction?: () => void }) => {
    const key = next.current++;
    // The same text twice is shown once (review UX M4: five "busy" toasts would push an unread error out).
    setItems((list) => [...list.filter((t) => t.title !== text.title || t.description !== text.description), { ...text, key }].slice(-MAX_TOASTS));
  }, []);
  const close = useCallback((key: number) => setItems((list) => list.filter((t) => t.key !== key)), []);
  const api = useMemo<ToastApi>(() => ({
    show: (id, onAction) => push(onAction ? { ...TOAST_TEXT[id], onAction } : TOAST_TEXT[id]),
    failure: (error) => {
      const reference = referenceText(error);
      push(reference ? { tone: 'error', title: failureText(error), description: reference } : { tone: 'error', title: failureText(error) });
    },
  }), [push]);

  return (
    <ToastContext.Provider value={api}>
      {children}
      <ToastViewport>
        {items.map((t) => <Toast key={t.key} tone={t.tone} title={t.title} description={t.description} onClose={() => close(t.key)}
          action={t.actionLabel && t.onAction ? (
            <Button size="sm" variant="secondary" onClick={() => { close(t.key); t.onAction?.(); }}>{t.actionLabel}</Button>
          ) : undefined} />)}
      </ToastViewport>
    </ToastContext.Provider>
  );
}
