import { ApiError, isRecord, request } from './client';
import { QUOTE_REF } from './quotes';

// Staff order screens (EP-10e, UC-04; StaffDecisionController, OrderReconciliationController; docs/design/specs/60).
// SALES of the customer's team only, checked by the backend at the URL and in the services; an order of another team
// and a missing one answer the same 404. Every list read is audited (STAFF_LIST_READ, A-52), so the screens read on
// entry, after a write and on "Tải lại" only. The lists carry no price, customer or ERP approval state (UX-10).
// Fails closed: a field this client does not know, a value outside the backend's own format or more rows than the
// backend's cap rejects the whole answer (as A-70), so nothing unreviewed reaches the screen.

/** Same format as the backend (DraftOrderOutcome.ERP_ORDER_REF, ExternalRef.FORMAT). */
export const ERP_REF = /^[A-Za-z0-9:_.-]{1,64}$/;
/** DraftOrderStore: at most 50 rows, oldest first. */
export const MAX_ROWS = 50;

export type Decision = 'APPROVED' | 'REJECTED';
export type Finding = 'CREATED' | 'ABSENT';
export type DecidedStatus = 'STAFF_APPROVED' | 'STAFF_REJECTED';
export type ReconciledStatus = 'RECONCILED_CREATED' | 'RECONCILED_ABSENT';

export interface AwaitingOrder {
  requestId: number;
  quoteRef: string;
  quoteVersion: number;
  erpOrderRef: string;
  /** When the ERP created the draft; null when the backend has no time. */
  since: Date | null;
}

export interface UnknownOrder {
  requestId: number;
  quoteRef: string;
  quoteVersion: number;
  externalRef: string;
  since: Date | null;
  /** The ERP number reported after the wait expired; only CREATED with exactly this number is accepted then. */
  reportedErpOrderRef: string | null;
}

const AWAITING_KEYS = ['requestId', 'quoteRef', 'quoteVersion', 'erpOrderRef', 'since'];
const UNKNOWN_KEYS = ['requestId', 'quoteRef', 'quoteVersion', 'externalRef', 'since', 'reportedErpOrderRef'];
const RESULT_KEYS = ['requestId', 'status'];
const onlyKnownKeys = (value: Record<string, unknown>, keys: string[]) => Object.keys(value).every((k) => keys.includes(k));

const isRequestId = (value: unknown): value is number => typeof value === 'number' && Number.isSafeInteger(value) && value >= 1;
const isVersion = (value: unknown): value is number => typeof value === 'number' && Number.isInteger(value) && value >= 1 && value <= 999_999;
const isRef = (value: unknown): value is string => typeof value === 'string' && ERP_REF.test(value);

/** What the backend writes (`Instant.toString()`): ISO-8601 in UTC. Anything else is refused, not guessed (security review L2). */
const INSTANT = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(:\d{2}(\.\d{1,9})?)?Z$/;

function decodeSince(value: unknown): Date | null {
  if (value === null) return null;
  if (typeof value !== 'string' || !INSTANT.test(value)) throw new ApiError('invalid-response');
  const since = new Date(value);
  if (Number.isNaN(since.getTime())) throw new ApiError('invalid-response');
  return since;
}

export function decodeAwaiting(value: unknown): AwaitingOrder {
  if (!isRecord(value) || !onlyKnownKeys(value, AWAITING_KEYS) || !isRequestId(value.requestId)
      || typeof value.quoteRef !== 'string' || !QUOTE_REF.test(value.quoteRef) || !isVersion(value.quoteVersion)
      || !isRef(value.erpOrderRef) || !('since' in value)) {
    throw new ApiError('invalid-response');
  }
  return { requestId: value.requestId, quoteRef: value.quoteRef, quoteVersion: value.quoteVersion, erpOrderRef: value.erpOrderRef,
    since: decodeSince(value.since) };
}

export function decodeUnknown(value: unknown): UnknownOrder {
  if (!isRecord(value) || !onlyKnownKeys(value, UNKNOWN_KEYS) || !isRequestId(value.requestId)
      || typeof value.quoteRef !== 'string' || !QUOTE_REF.test(value.quoteRef) || !isVersion(value.quoteVersion)
      || !isRef(value.externalRef) || !('since' in value)
      || !(value.reportedErpOrderRef === null || isRef(value.reportedErpOrderRef))) {
    throw new ApiError('invalid-response');
  }
  return { requestId: value.requestId, quoteRef: value.quoteRef, quoteVersion: value.quoteVersion, externalRef: value.externalRef,
    since: decodeSince(value.since), reportedErpOrderRef: value.reportedErpOrderRef };
}

function decodeList<T>(value: unknown, decode: (item: unknown) => T): T[] {
  if (!Array.isArray(value) || value.length > MAX_ROWS) throw new ApiError('invalid-response');
  return value.map(decode);
}

export async function listAwaiting(): Promise<AwaitingOrder[]> {
  return decodeList(await request('/api/internal/orders/awaiting-decision'), decodeAwaiting);
}

export async function listUnknown(): Promise<UnknownOrder[]> {
  return decodeList(await request('/api/internal/orders/unknown'), decodeUnknown);
}

/** Thrown before anything is sent: the request would break the backend's own rules. */
const notSent = () => new ApiError('invalid-response', null, null, null, false);

/** The answer must be this order with the status of this decision; anything else means the outcome is unknown. */
function expectResult(value: unknown, requestId: number, status: string): void {
  if (!isRecord(value) || !onlyKnownKeys(value, RESULT_KEYS) || value.requestId !== requestId || value.status !== status) {
    throw new ApiError('invalid-response');
  }
}

const DECIDED: Record<Decision, DecidedStatus> = { APPROVED: 'STAFF_APPROVED', REJECTED: 'STAFF_REJECTED' };

/**
 * Records what SALES did in the ERP (A-15, A-43: the decision only, no free text). Final: the same decision again answers
 * the current state (safe on a double click), the other one is a 409.
 */
export async function recordDecision(requestId: number, decision: Decision): Promise<DecidedStatus> {
  if (!isRequestId(requestId) || !Object.hasOwn(DECIDED, decision)) throw notSent();
  const value = await request(`/api/internal/orders/${requestId}/staff-decision`, { method: 'POST', json: { decision } });
  expectResult(value, requestId, DECIDED[decision]);
  return DECIDED[decision];
}

const RECONCILED: Record<Finding, ReconciledStatus> = { CREATED: 'RECONCILED_CREATED', ABSENT: 'RECONCILED_ABSENT' };

/**
 * Records what SALES found in the ERP for an unknown outcome (ADR-009). Never resends anything to the ERP (UX-08).
 * CREATED needs the ERP number; ABSENT sends none (FE-UI-D38).
 */
export async function recordReconciliation(requestId: number, finding: Finding, erpOrderRef: string | null): Promise<ReconciledStatus> {
  if (!isRequestId(requestId) || !Object.hasOwn(RECONCILED, finding)) throw notSent();
  if (finding === 'CREATED' ? !isRef(erpOrderRef) : erpOrderRef !== null) throw notSent();
  const json = finding === 'CREATED' ? { outcome: finding, erpOrderRef } : { outcome: finding };
  const value = await request(`/api/internal/orders/${requestId}/reconcile`, { method: 'POST', json });
  expectResult(value, requestId, RECONCILED[finding]);
  return RECONCILED[finding];
}
