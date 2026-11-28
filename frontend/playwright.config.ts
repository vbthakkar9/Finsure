import { defineConfig, devices } from '@playwright/test';

/**
 * End-to-end tests run against a locally running backend (./gradlew bootRun) and the Vite
 * dev server (started automatically below). Set E2E_BASE_URL to test another deployment.
 */
export default defineConfig({
  testDir: './e2e',
  timeout: 60_000,
  expect: { timeout: 15_000 },
  retries: 0,
  reporter: [['list']],
  use: {
    baseURL: process.env.E2E_BASE_URL ?? 'http://localhost:5173',
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
  },
  projects: [{ name: 'chromium', use: { ...devices['Desktop Chrome'] } }],
  webServer: process.env.E2E_BASE_URL
    ? undefined
    // Serves the production bundle (run `npm run build` first); /api is proxied to the backend.
    : { command: 'npx vite preview --port 5173 --strictPort', url: 'http://localhost:5173', reuseExistingServer: true, timeout: 120_000 },
});
