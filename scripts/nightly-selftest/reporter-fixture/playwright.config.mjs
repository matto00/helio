// Runs the planted spec with the reporter under test. No browser: no test takes the `page` fixture.
import { defineConfig } from "@playwright/test";

export default defineConfig({
  testDir: ".",
  testMatch: "planted.pw.ts",
  outputDir: process.env.PLANTED_OUTPUT,
  reporter: [["list"], [process.env.PLANTED_REPORTER]],
});
