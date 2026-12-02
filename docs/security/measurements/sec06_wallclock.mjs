// SEC06-WALLCLOCK (A-99): measures with the wall clock how long the AI keeps answering on one instance after OPS
// switched it off on another instance (SEC-06: <= 60 s; ADR-013: the switch is cached for at most 30 s per instance).
//
// Setup (docs/security/measurements/README.md): two backends from the same jar on the same database (A and B), the
// Fake provider of frontend/e2e/fakeProvider.mjs behind both, synthetic demo users only. Node 22, no dependencies.
// Prints times, counts and the verdict only: never a password, cookie, token or message body.
//
// One round, worst case on purpose: (1) OPS turns the AI on at A and the script leaves B alone for longer than the
// cache, so B's cached state is stale; (2) a customer message to B makes B read the switch now (on) and calls the
// provider; (3) at once OPS turns the AI off at A: T0; (4) every PROBE_MS a new message of that customer goes to B
// until B hands it to staff without a provider call: T1. Measured: T1 - T0 (an upper bound, at most PROBE_MS late).

const A = process.env.SEC06_A_URL ?? 'http://127.0.0.1:8080';
const B = process.env.SEC06_B_URL ?? 'http://127.0.0.1:8081';
const FAKE = process.env.SEC06_FAKE_URL ?? 'http://127.0.0.1:18090';
const FAKE_TOKEN = process.env.APAS_E2E_FAKE_TOKEN ?? '';
const PASSWORD = process.env.APAS_DEMO_PASSWORD ?? '';
const ROUNDS = ['cust-a', 'cust-b', 'cust-c'].slice(0, Number(process.env.SEC06_ROUNDS ?? '3'));
const CACHE_MS = 30_000;
const PROBE_MS = 2_000;
/** SEC-06. Overridable only for the negative control of the script itself (README). */
const LIMIT_MS = Number(process.env.SEC06_LIMIT_MS ?? '60000');

if (PASSWORD === '' || FAKE_TOKEN.length < 32) {
  console.error('sec06: APAS_DEMO_PASSWORD and APAS_E2E_FAKE_TOKEN are required');
  process.exit(2);
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

/** A browser-like client for one instance: its own cookie jar, a fresh CSRF token before every write. */
function client(base) {
  const jar = new Map();
  const cookieHeader = () => [...jar].map(([k, v]) => `${k}=${v}`).join('; ');
  const keep = (response) => {
    for (const line of response.headers.getSetCookie?.() ?? []) {
      const [pair] = line.split(';');
      const i = pair.indexOf('=');
      if (i > 0) jar.set(pair.slice(0, i).trim(), pair.slice(i + 1).trim());
    }
  };
  async function call(method, path, { json, form } = {}) {
    const headers = { Accept: 'application/json' };
    if (method !== 'GET') {
      const csrf = await call('GET', '/api/auth/csrf');
      headers[csrf.body.headerName] = csrf.body.token;
    }
    // After the CSRF read: that read may have opened the session the token belongs to.
    headers.Cookie = cookieHeader();
    let body;
    if (json !== undefined) { headers['Content-Type'] = 'application/json'; body = JSON.stringify(json); }
    if (form !== undefined) { headers['Content-Type'] = 'application/x-www-form-urlencoded'; body = new URLSearchParams(form).toString(); }
    const response = await fetch(base + path, { method, headers, body, redirect: 'manual' });
    keep(response);
    const text = await response.text();
    let parsed = null;
    try { parsed = text ? JSON.parse(text) : null; } catch { parsed = null; }
    return { status: response.status, body: parsed };
  }
  return {
    call,
    async signIn(username) {
      const r = await call('POST', '/api/auth/login', { form: { username, password: PASSWORD } });
      if (r.status !== 200) throw new Error(`sign-in ${username} at ${base}: ${r.status}`);
    },
  };
}

async function providerCalls() {
  const r = await fetch(`${FAKE}/__e2e/calls`, { headers: { 'X-E2E-Token': FAKE_TOKEN } });
  if (r.status !== 200) throw new Error(`fake provider: ${r.status}`);
  return (await r.json()).calls;
}

async function setSwitch(ops, enabled) {
  const r = await ops.call('POST', '/api/ops/kill-switch', { json: { enabled } });
  if (r.status !== 200 || r.body?.aiEnabled !== enabled) throw new Error(`switch ${enabled}: ${r.status}`);
}

/** One customer message to B; answers whether it went to staff and how many provider calls it caused. */
async function probe(customer, conversationId) {
  const before = await providerCalls();
  const sentAt = Date.now();
  const r = await customer.call('POST', `/api/demo/conversations/${conversationId}/messages`,
    { json: { clientEventId: crypto.randomUUID(), text: 'Xin chào' } });
  if (r.status !== 200) throw new Error(`message to B: ${r.status} ${r.body?.code ?? ''}`);
  return { sentAt, handedOff: r.body.handedOff === true, calls: (await providerCalls()) - before };
}

async function round(opsA, username) {
  await setSwitch(opsA, true);
  // B is not called for longer than its cache, so its next request reads the switch from the database.
  await sleep(CACHE_MS + 2_000);
  const customer = client(B);
  await customer.signIn(username);
  const created = await customer.call('POST', '/api/demo/conversations');
  if (created.status !== 201 && created.status !== 200) throw new Error(`conversation at B: ${created.status}`);
  const conversationId = created.body.conversationId;

  const warm = await probe(customer, conversationId);
  if (warm.handedOff || warm.calls !== 1) throw new Error(`control failed: B did not answer with the AI on (calls ${warm.calls})`);
  const t0 = Date.now();
  await setSwitch(opsA, false);
  const t0Done = Date.now();

  let answeredAfterOff = 0;
  for (;;) {
    await sleep(PROBE_MS);
    const p = await probe(customer, conversationId);
    if (p.handedOff) {
      if (p.calls !== 0) throw new Error(`handed off but the provider was called ${p.calls}×`);
      return { username, cacheReadBeforeOffMs: t0 - warm.sentAt, switchWriteMs: t0Done - t0,
        aiStillAnsweredMs: p.sentAt - t0, answeredAfterOff };
    }
    if (p.calls !== 1) throw new Error(`unexpected provider calls ${p.calls} while B still answered`);
    answeredAfterOff += 1;
    if (Date.now() - t0 > LIMIT_MS + PROBE_MS) {
      return { username, aiStillAnsweredMs: Date.now() - t0, answeredAfterOff, overLimit: true };
    }
  }
}

const opsA = client(A);
await opsA.signIn('ops-1');
const results = [];
try {
  for (const username of ROUNDS) {
    const r = await round(opsA, username);
    results.push(r);
    console.log(`sec06 round ${results.length} (${r.username}): AI still answered on B for ${(r.aiStillAnsweredMs / 1000).toFixed(1)} s after the switch-off at A`
      + ` (B read the switch ${r.cacheReadBeforeOffMs ?? '?'} ms before; ${r.answeredAfterOff} answers after the switch-off)`);
  }
} finally {
  await setSwitch(opsA, true).catch(() => console.error('sec06: could not turn the AI back on, do it as OPS'));
}
const worst = Math.max(...results.map((r) => r.aiStillAnsweredMs));
const pass = results.every((r) => !r.overLimit && r.aiStillAnsweredMs <= LIMIT_MS);
console.log(`sec06 worst ${(worst / 1000).toFixed(1)} s (probe step ${PROBE_MS / 1000} s, limit ${LIMIT_MS / 1000} s): ${pass ? 'PASS' : 'FAIL'}`);
process.exit(pass ? 0 : 1);
