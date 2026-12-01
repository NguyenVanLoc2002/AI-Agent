import { afterEach, describe, expect, it, vi } from 'vitest';
import { fakeBackend, json } from '../test/fakeBackend';
import { ApiError } from './client';
import { decodeAwaiting, decodeUnknown, listAwaiting, listUnknown, recordDecision, recordReconciliation } from './orders';

// EP-10e (A-95): decoders fail closed (A-70) and writes check the answer is this order with this outcome.

const AWAITING = { requestId: 7, quoteRef: 'BG-7K2M9QXA', quoteVersion: 2, erpOrderRef: 'DN-DEMO-000171', since: '2026-11-28T09:05:00Z' };
const UNKNOWN = { requestId: 9, quoteRef: 'BG-3C8E4HPZ', quoteVersion: 1, externalRef: 'APAS-DEMO:7F2A.91', since: null, reportedErpOrderRef: null };

afterEach(() => vi.unstubAllGlobals());

describe('decodeAwaiting', () => {
  it('reads a row with and without a time', () => {
    expect(decodeAwaiting(AWAITING)).toEqual({ ...AWAITING, since: new Date('2026-11-28T09:05:00Z') });
    expect(decodeAwaiting({ ...AWAITING, since: null }).since).toBeNull();
  });

  it.each([
    ['an extra field', { ...AWAITING, price: '1250000' }],
    ['a customer field', { ...AWAITING, customerName: 'x' }],
    ['no time field', { requestId: 7, quoteRef: 'BG-7K2M9QXA', quoteVersion: 2, erpOrderRef: 'DN-1' }],
    ['an unreadable time', { ...AWAITING, since: 'yesterday' }],
    ['a time that is not ISO-8601 UTC', { ...AWAITING, since: '1' }],
    ['a time with an offset', { ...AWAITING, since: '2026-11-28T09:05:00+07:00' }],
    ['a quote ref of another format', { ...AWAITING, quoteRef: 'BG-2026-0412' }],
    ['an ERP number with a space', { ...AWAITING, erpOrderRef: 'DN 1' }],
    ['an ERP number over 64 characters', { ...AWAITING, erpOrderRef: 'A'.repeat(65) }],
    ['a missing ERP number', { ...AWAITING, erpOrderRef: null }],
    ['a request ID of 0', { ...AWAITING, requestId: 0 }],
    ['a request ID as text', { ...AWAITING, requestId: '7' }],
    ['version 0', { ...AWAITING, quoteVersion: 0 }],
    ['not an object', [AWAITING]],
  ])('fails closed on %s', (_name, value) => {
    expect(() => decodeAwaiting(value)).toThrow(ApiError);
  });
});

describe('decodeUnknown', () => {
  it('reads the reported ERP number', () => {
    expect(decodeUnknown({ ...UNKNOWN, reportedErpOrderRef: 'DN-DEMO-000178' }).reportedErpOrderRef).toBe('DN-DEMO-000178');
    expect(decodeUnknown(UNKNOWN)).toEqual(UNKNOWN);
  });

  it.each([
    ['an extra field', { ...UNKNOWN, erpStatus: 'APPROVED' }],
    ['a bad reported number', { ...UNKNOWN, reportedErpOrderRef: 'số 1' }],
    ['no reported field', { requestId: 9, quoteRef: 'BG-3C8E4HPZ', quoteVersion: 1, externalRef: 'X', since: null }],
    ['a bad external ref', { ...UNKNOWN, externalRef: '' }],
  ])('fails closed on %s', (_name, value) => {
    expect(() => decodeUnknown(value)).toThrow(ApiError);
  });
});

describe('lists', () => {
  it('reads both lists from their endpoints', async () => {
    const backend = fakeBackend({
      'GET /api/internal/orders/awaiting-decision': () => json(200, [AWAITING]),
      'GET /api/internal/orders/unknown': () => json(200, [UNKNOWN]),
    });
    expect(await listAwaiting()).toHaveLength(1);
    expect(await listUnknown()).toHaveLength(1);
    expect(backend.apiCalls().map((c) => `${c.method} ${c.path}`))
      .toEqual(['GET /api/internal/orders/awaiting-decision', 'GET /api/internal/orders/unknown']);
  });

  it('rejects more rows than the backend cap and a non-list', async () => {
    const rows = Array.from({ length: 51 }, (_, i) => ({ ...AWAITING, requestId: i + 1 }));
    fakeBackend({
      'GET /api/internal/orders/awaiting-decision': () => json(200, rows),
      'GET /api/internal/orders/unknown': () => json(200, { items: [] }),
    });
    await expect(listAwaiting()).rejects.toMatchObject({ kind: 'invalid-response' });
    await expect(listUnknown()).rejects.toMatchObject({ kind: 'invalid-response' });
  });

  it('one bad row rejects the whole list', async () => {
    fakeBackend({ 'GET /api/internal/orders/awaiting-decision': () => json(200, [AWAITING, { ...AWAITING, requestId: 8, total: '1' }]) });
    await expect(listAwaiting()).rejects.toMatchObject({ kind: 'invalid-response' });
  });
});

describe('recordDecision', () => {
  it('sends only the decision, with the CSRF token, and checks the answer', async () => {
    const backend = fakeBackend({ 'POST /api/internal/orders/7/staff-decision': () => json(200, { requestId: 7, status: 'STAFF_REJECTED' }) });
    expect(await recordDecision(7, 'REJECTED')).toBe('STAFF_REJECTED');
    const call = backend.apiCalls()[0]!;
    expect(JSON.parse(call.body ?? '')).toEqual({ decision: 'REJECTED' });
    expect(call.headers['x-csrf-token']).toBeDefined();
  });

  it.each([
    ['another status', { requestId: 7, status: 'STAFF_REJECTED' }],
    ['another order', { requestId: 8, status: 'STAFF_APPROVED' }],
    ['an extra field', { requestId: 7, status: 'STAFF_APPROVED', note: 'x' }],
  ])('treats %s in the answer as an unknown outcome', async (_name, answer) => {
    fakeBackend({ 'POST /api/internal/orders/7/staff-decision': () => json(200, answer) });
    await expect(recordDecision(7, 'APPROVED')).rejects.toMatchObject({ kind: 'invalid-response', sent: true });
  });

  it('sends nothing for an invalid request ID or decision', async () => {
    const backend = fakeBackend({});
    await expect(recordDecision(0, 'APPROVED')).rejects.toMatchObject({ sent: false });
    await expect(recordDecision(7, 'MAYBE' as 'APPROVED')).rejects.toMatchObject({ sent: false });
    await expect(recordDecision(7, 'constructor' as 'APPROVED')).rejects.toMatchObject({ sent: false });
    await expect(recordReconciliation(7, 'toString' as 'ABSENT', null)).rejects.toMatchObject({ sent: false });
    expect(backend.calls).toHaveLength(0);
  });
});

describe('recordReconciliation', () => {
  it('sends the ERP number with CREATED and none with ABSENT', async () => {
    const backend = fakeBackend({
      'POST /api/internal/orders/9/reconcile': (call) => {
        const body = JSON.parse(call.body ?? '') as { outcome: string };
        return json(200, { requestId: 9, status: `RECONCILED_${body.outcome}` });
      },
    });
    expect(await recordReconciliation(9, 'CREATED', 'DN-DEMO-000176')).toBe('RECONCILED_CREATED');
    expect(await recordReconciliation(9, 'ABSENT', null)).toBe('RECONCILED_ABSENT');
    expect(backend.apiCalls().map((c) => JSON.parse(c.body ?? '')))
      .toEqual([{ outcome: 'CREATED', erpOrderRef: 'DN-DEMO-000176' }, { outcome: 'ABSENT' }]);
  });

  it.each([
    ['CREATED without a number', 'CREATED', null],
    ['CREATED with a bad number', 'CREATED', 'DN 000/176'],
    ['ABSENT with a number', 'ABSENT', 'DN-1'],
  ] as const)('sends nothing for %s', async (_name, finding, ref) => {
    const backend = fakeBackend({});
    await expect(recordReconciliation(9, finding, ref)).rejects.toMatchObject({ sent: false });
    expect(backend.calls).toHaveLength(0);
  });

  it('treats an answer with the other finding as an unknown outcome', async () => {
    fakeBackend({ 'POST /api/internal/orders/9/reconcile': () => json(200, { requestId: 9, status: 'RECONCILED_ABSENT' }) });
    await expect(recordReconciliation(9, 'CREATED', 'DN-1')).rejects.toMatchObject({ kind: 'invalid-response' });
  });
});
