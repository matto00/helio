import { defineConfig, devices } from "@playwright/test";
import baseConfig from "./playwright.config";

// HEL-450 -- dedicated config for the on-demand Android Chrome device-plan runner
// (e2e/device-plans/*.devplan.ts). The `.devplan.ts` suffix is outside Playwright's default test match, so CI
// (e2e-shard.mjs discovers through the base config) and a bare `npm run e2e` never list or run it. Lives at the repo
// root, beside playwright.regression.config.ts, because the base config's globalSetup/globalTeardown/webServer paths
// resolve from the config file's own folder.
//
// Run (a production build is required; see e2e/README.md "Device-plan runner"):
//   DEV_PORT=<dev> BACKEND_PORT=<backend> DATABASE_URL=<lane db> DB_USER=$USER \
//     HEL450_REPORT=<abs path>.json npm run e2e:prod-build -- --config playwright.devplan.config.ts
// `npm run e2e:prod-build` builds the frontend, serves it with `vite preview` on DEV_PORT and stops that server on every
// exit path; this config replaces the base projects, so it does not need the prod-build project partition.
export default defineConfig({
  ...baseConfig,
  testDir: "./e2e/device-plans",
  testMatch: /\.devplan\.ts$/,
  testIgnore: [],
  projects: [
    {
      name: "android-chrome",
      use: { ...devices["Pixel 7"], serviceWorkers: "allow" },
    },
  ],
  // The plan has 35 s waits (the auto-save window) and per-step multi-orientation tours.
  timeout: 180_000,
  workers: 1,
  reporter: [
    ["list"],
    ["json", { outputFile: process.env.HEL450_REPORT ?? "test-results/hel450-report.json" }],
  ],
});
