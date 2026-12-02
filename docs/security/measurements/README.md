# Wall-clock measurements

Measurements that need real processes and a real clock, which the JUnit suite cannot give. Synthetic demo users and the
Fake provider only; the scripts print times, counts and a verdict, never a password, cookie, token or message body.

## SEC06-WALLCLOCK: kill switch across two instances (A-99)

`sec06_wallclock.mjs` (Node 22, no dependencies) measures how long instance B keeps calling the AI after OPS switched
it off on instance A. SEC-06 asks for at most 60 s; ADR-013 caches the switch for at most 30 s per instance
(`apas.kill-switch.cache-ttl`, `JdbcKillSwitch.MAX_TTL`).

Each round is the worst case on purpose: B is left alone for longer than its cache, a customer message makes B read the
switch (on) and call the provider, and right after that OPS turns the AI off at A (T0). A new message of that customer
goes to B every 2 s until B hands it to staff without calling the provider. The result is an upper bound, at most one
probe step late. Three rounds, one customer each (cust-a, cust-b, cust-c), so no rate limit is reached
(`messages-per-conversation-per-hour: 30`).

### Run

1. A fresh local database (the per-customer limits count per hour): compose project of your choice, e.g.
   `APP_DB_PORT=55432 docker compose -p apas-e2e up -d --wait` in `backend/` after `down -v`.
2. Build the jar: `./mvnw -B -DskipTests clean package` (with or without `-Pwith-frontend`).
3. Start the Fake provider: `APAS_E2E_FAKE_TOKEN=<64 random hex> node frontend/e2e/fakeProvider.mjs` (127.0.0.1:18090).
4. Start instance A, wait until it is up (it runs Flyway), then instance B, from the same jar, with profiles
   `local,demo`, `APAS_DEMO_PASSWORD`, `APP_DB_PASSWORD`, `APP_DB_URL` of that database and
   `APAS_GATEWAY_PROVIDER_BASE_URL=http://127.0.0.1:18090`; `SERVER_PORT=8080` for A and `8081` for B.
5. `APAS_DEMO_PASSWORD=… APAS_E2E_FAKE_TOKEN=<same token> node docs/security/measurements/sec06_wallclock.mjs`
   (`SEC06_A_URL`, `SEC06_B_URL`, `SEC06_FAKE_URL` if not the defaults). Exit 0 = PASS, 1 = FAIL, 2 = setup missing.

The script leaves the AI switched on. Negative control of the script itself: `SEC06_ROUNDS=1 SEC06_LIMIT_MS=20000`
must end with FAIL (the cache keeps B answering for about 30 s).

### Results

`results-sec06-2026-12-02.log`.
