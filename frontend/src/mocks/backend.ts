// FE-UI-P2 (A-80 D05, P2-T10): a stand-in for the backend, for development and tests only. It is never part of the
// production bundle: main.tsx imports it behind `import.meta.env.DEV`, and `scripts/verify-no-mocks.mjs` fails the
// build if this marker reaches dist/. It answers only endpoints that exist in the backend today, with the shapes the
// app's own decoders accept (src/mocks/backend.test.ts runs every answer through them). Synthetic data only: no real
// customer, price, credential or trace. No business rule lives here; the real backend stays the authority.
export const MOCK_MARKER = 'APAS_MOCK_BACKEND_DEV_ONLY';

type Role = 'OPS' | 'SALES' | 'SECREV' | 'CUST';

/** Sign-in names of the mock (any other name, or a password other than MOCK_PASSWORD, is refused like the backend). */
export const MOCK_USERS: Readonly<Record<string, Role>> = { ops: 'OPS', sales: 'SALES', secrev: 'SECREV', cust: 'CUST' };
export const MOCK_PASSWORD = 'mock';

const CONVERSATION = 'cv_MockConversation000001';
const TRACE = '00000000-0000-4000-8000-00000000f00d';

interface AwaitingRow { requestId: number; quoteRef: string; quoteVersion: number; erpOrderRef: string; since: string | null }
interface UnknownRow { requestId: number; quoteRef: string; quoteVersion: number; externalRef: string; since: string | null; reportedErpOrderRef: string | null }

interface State {
  role: Role | null;
  aiEnabled: boolean;
  since: string;
  // EP-10e (A-95): synthetic orders, so G1/G2 can be tried in `dev:mock`. A write only moves a row like the backend
  // answers it; the backend's state machine (DraftOrderState) stays the authority.
  awaiting: AwaitingRow[];
  unknown: UnknownRow[];
  /** Decisions already recorded: the same one again answers the same status, the other one 409 (like the backend). */
  decided: Map<number, string>;
}

const AWAITING: AwaitingRow[] = [
  { requestId: 101, quoteRef: 'BG-7K2M9QXA', quoteVersion: 2, erpOrderRef: 'DN-DEMO-000171', since: '2026-11-28T09:05:00Z' },
  { requestId: 102, quoteRef: 'BG-4HPZ8RTE', quoteVersion: 1, erpOrderRef: 'DN-DEMO-000174', since: null },
];
const UNKNOWN: UnknownRow[] = [
  { requestId: 201, quoteRef: 'BG-3C8E4HPZ', quoteVersion: 1, externalRef: 'APAS-DEMO-7F2A91', since: '2026-11-29T07:02:00Z', reportedErpOrderRef: null },
  { requestId: 202, quoteRef: 'BG-9WXK2MNA', quoteVersion: 2, externalRef: 'APAS-DEMO-3C08E4', since: '2026-11-30T04:37:00Z', reportedErpOrderRef: 'DN-DEMO-000178' },
];
const ERP_REF = /^[A-Za-z0-9:_.-]{1,64}$/;

const AREAS: ReadonlyArray<readonly [string, Role]> = [
  ['/api/ops/', 'OPS'],
  ['/api/internal/', 'SALES'],
  ['/api/demo/security/', 'SECREV'],
  ['/api/demo/conversations', 'CUST'],
  ['/api/demo/quotes', 'CUST'],
];

// Every mock answer carries the marker in a header, so the marker string is referenced wherever this module is bundled
// (it cannot be dropped as dead code) and a developer can tell a mock answer in the network panel.
const json = (status: number, body: unknown) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json', 'X-Apas-Mock': MOCK_MARKER } });
const problem = (status: number, code: string) =>
  new Response(JSON.stringify({ status, code, traceId: TRACE }), { status, headers: { 'Content-Type': 'application/problem+json', 'X-Apas-Mock': MOCK_MARKER } });

export function createMockFetch(initialRole: Role | null = null): typeof fetch {
  const state: State = { role: initialRole, aiEnabled: true, since: '2026-11-26T08:00:00Z', awaiting: [...AWAITING], unknown: [...UNKNOWN], decided: new Map() };

  return async (input, init) => {
    const url = new URL(String(input), 'http://mock.local');
    const method = (init?.method ?? 'GET').toUpperCase();
    const route = `${method} ${url.pathname}`;
    const body = typeof init?.body === 'string' ? init.body : '';

    if (route === 'GET /api/auth/csrf') return json(200, { headerName: 'X-CSRF-TOKEN', token: 'mock-csrf-token' });
    if (route === 'POST /api/auth/login') {
      const form = new URLSearchParams(body);
      const role = MOCK_USERS[form.get('username') ?? ''];
      if (!role || form.get('password') !== MOCK_PASSWORD) return problem(401, 'UNAUTHENTICATED');
      state.role = role;
      return json(200, { role, customerLinked: role === 'CUST' });
    }
    if (route === 'POST /api/auth/logout') { state.role = null; return new Response(null, { status: 204 }); }
    if (state.role === null) return problem(401, 'UNAUTHENTICATED');
    if (route === 'GET /api/auth/session') return json(200, { role: state.role, customerLinked: state.role === 'CUST' });

    // Each URL area answers only its role, like the backend's URL rules (RBAC_MATRIX EP-08a, EP-09a/b, A-62);
    // another role gets 403 before the path is looked at.
    const area = AREAS.find(([prefix]) => url.pathname.startsWith(prefix));
    if (area && area[1] !== state.role) return problem(403, 'FORBIDDEN');
    if (url.pathname === '/api/ops/kill-switch') {
      if (method === 'POST') {
        const enabled = (JSON.parse(body || '{}') as { enabled?: unknown }).enabled;
        if (typeof enabled !== 'boolean') return problem(400, 'VALIDATION');
        state.aiEnabled = enabled;
        state.since = new Date().toISOString();
      }
      return json(200, { aiEnabled: state.aiEnabled, reason: state.aiEnabled ? null : 'OPERATOR', since: state.since });
    }
    if (route === 'GET /api/internal/handoffs') {
      return json(200, [
        { handoffId: 1, conversationId: CONVERSATION, reasonCode: 'CUSTOMER_REQUEST', status: 'OPEN', openedAt: '2026-11-26T07:50:00Z', mine: false, followUpReasonCode: null },
      ]);
    }
    if (route === 'GET /api/internal/orders/awaiting-decision') return json(200, state.awaiting);
    if (route === 'GET /api/internal/orders/unknown') return json(200, state.unknown);
    const write = /^POST \/api\/internal\/orders\/(\d+)\/(staff-decision|reconcile)$/.exec(route);
    if (write) {
      const requestId = Number(write[1]);
      const input = JSON.parse(body || '{}') as { decision?: unknown; outcome?: unknown; erpOrderRef?: unknown };
      if (write[2] === 'staff-decision') {
        if (input.decision !== 'APPROVED' && input.decision !== 'REJECTED') return problem(400, 'VALIDATION');
        const status = `STAFF_${input.decision}`;
        const earlier = state.decided.get(requestId);
        if (earlier !== undefined) return earlier === status ? json(200, { requestId, status }) : problem(409, 'CONFLICT');
        const row = state.awaiting.find((r) => r.requestId === requestId);
        if (!row) return problem(404, 'NOT_FOUND');
        state.awaiting = state.awaiting.filter((r) => r !== row);
        state.decided.set(requestId, status);
        return json(200, { requestId, status });
      }
      const created = input.outcome === 'CREATED';
      if ((!created && input.outcome !== 'ABSENT') || (created ? typeof input.erpOrderRef !== 'string' || !ERP_REF.test(input.erpOrderRef) : input.erpOrderRef !== undefined)) {
        return problem(400, 'VALIDATION');
      }
      const row = state.unknown.find((r) => r.requestId === requestId);
      if (!row) return problem(404, 'NOT_FOUND');
      if (row.reportedErpOrderRef !== null && (!created || input.erpOrderRef !== row.reportedErpOrderRef)) return problem(409, 'CONFLICT');
      state.unknown = state.unknown.filter((r) => r !== row);
      if (created) {
        state.awaiting = [...state.awaiting, { requestId, quoteRef: row.quoteRef, quoteVersion: row.quoteVersion, erpOrderRef: input.erpOrderRef as string, since: null }];
      }
      return json(200, { requestId, status: created ? 'RECONCILED_CREATED' : 'RECONCILED_ABSENT' });
    }
    if (route === 'GET /api/demo/security/events') return json(200, { events: [], next: null });
    if (route === 'POST /api/demo/conversations') return json(201, { conversationId: CONVERSATION });
    if (route === `GET /api/demo/conversations/${CONVERSATION}`) return json(200, { state: 'BOT' });
    if (route === `GET /api/demo/conversations/${CONVERSATION}/messages`) return json(200, []);
    if (route === `POST /api/demo/conversations/${CONVERSATION}/messages`) {
      return json(200, { reply: 'Đây là câu trả lời mô phỏng, không có dữ liệu thật.', replyKind: 'TEXT', handedOff: false, duplicate: false, quoteCard: null });
    }
    return problem(404, 'NOT_FOUND');
  };
}
