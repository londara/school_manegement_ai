// req: S1-T19, TEST-PLAN §1 / §7 (E2E: Chrome desktop + Android emulation)
// Runs against a real stack (backend + PostgreSQL + Redis + this frontend). In CI: .github/workflows/ci.yml, job e2e.
// Needs E2E_BASE_URL, E2E_ADMIN_USERNAME and E2E_ADMIN_PASSWORD (the first-start super admin).
import { defineConfig, devices } from "@playwright/test";

export default defineConfig({
  testDir: "./e2e",
  fullyParallel: false,
  forbidOnly: !!process.env.CI,
  retries: 0, // flows change state (passwords); a retry would test a different situation
  workers: 2,
  // github: each failure becomes a public annotation on the CI run (readable without logging in)
  reporter: process.env.CI ? [["list"], ["github"], ["html", { open: "never" }]] : "list",
  timeout: 60_000,
  expect: { timeout: 10_000 },
  use: {
    baseURL: process.env.E2E_BASE_URL ?? "http://localhost:3000",
    trace: "retain-on-failure",
    screenshot: "only-on-failure",
  },
  projects: [
    { name: "setup", testMatch: /admin\.setup\.ts/ },
    { name: "desktop", use: { ...devices["Desktop Chrome"] }, dependencies: ["setup"], testMatch: /\.spec\.ts/ },
    { name: "android", use: { ...devices["Pixel 7"] }, dependencies: ["setup"], testMatch: /\.spec\.ts/ },
  ],
});
