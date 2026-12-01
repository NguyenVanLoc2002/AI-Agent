import '@testing-library/jest-dom/vitest';
import { cleanup, configure } from '@testing-library/react';
import { afterEach } from 'vitest';

// FE-SHELL-FLAKY: findBy*/waitFor wait up to 5 s instead of 1 s, so a loaded machine does not fail a test that only waits.
configure({ asyncUtilTimeout: 5_000 });

afterEach(() => {
  cleanup();
  window.localStorage.clear();
  window.sessionStorage.clear();
  // Hash routes (FE-UI-P2): every test starts at the root address, not at the screen an earlier test left open.
  window.history.replaceState(null, '', '/');
});
