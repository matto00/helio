import { expect, test } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import {
  fulfilSamples,
  record,
  seedBigQuerySource,
  seedCsvSource,
  seedPipeline,
  walk,
} from "./support/hel2288";

// HEL-2288: a source that is billed per read is not read until the user asks. Runs against the Vite dev server
// (React StrictMode on) and the real backend; only the sample endpoint is answered by the test.

const AUTH = { prefix: "hel2288", displayName: "HEL-2288", domain: "example.test" } as const;

/** What the same walk over a CSV source sent before this change (red-run/e2e.txt). */
const CSV_COUNTS: Record<string, number> = {
  "GET /api/data-sources": 1,
  "GET /api/data-sources/:id/sample": 1,
  "GET /api/outputs/:id/history": 2,
  "GET /api/outputs/:id/panels": 2,
  "GET /api/outputs/:id/rows": 4,
  "GET /api/pipelines": 1,
  "GET /api/pipelines/:id": 4,
  "GET /api/pipelines/:id/analyze": 4,
  "GET /api/pipelines/:id/capabilities": 4,
  "GET /api/pipelines/:id/outputs": 2,
  "GET /api/pipelines/:id/run-history": 2,
  "GET /api/pipelines/:id/schedule": 2,
  "GET /api/pipelines/:id/steps": 2,
  "GET /api/pipelines/:id/steps/:id/preview": 6,
  "GET /api/pipelines/:id?definition=true": 2,
  "PATCH /api/pipelines/:id": 1,
  "POST /api/pipelines/:id/draft/save": 1,
  "POST /api/pipelines/:id/outputs": 1,
  "POST /api/pipelines/:id/preview?outputId": 3,
};

test.describe("HEL-2288 samples of billed sources load on request", () => {
  test.use({ viewport: { width: 1280, height: 800 }, actionTimeout: 15_000 });
  test.describe.configure({ timeout: 180_000 });

  test("a BigQuery pipeline is opened and edited without a read, then loaded once", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "billed" });
    const pipelineId = await seedPipeline(page, await seedBigQuerySource(page, "hel2288-events"));
    await fulfilSamples(page);
    const requests = record(page);

    await walk(page, pipelineId, requests);
    console.log(`HEL2288-COUNT billed ${JSON.stringify(requests.counts(), null, 1)}`);

    expect.soft(requests.sampleRequests(), "sample requests before the button").toEqual([]);
    expect(requests.unlisted(), "requests outside the shared `sent` list").toEqual([]);

    await page.getByRole("button", { name: "Read a sample of hel2288-events" }).first().click();
    await requests.settle();
    await page.getByRole("button", { name: /^Step 2:/ }).click();
    await requests.settle();
    expect(requests.sampleRequests()).toEqual(["GET /api/data-sources/:id/sample?load=true"]);
    expect(requests.unlisted()).toEqual([]);
  });

  test("a CSV pipeline sends the same requests as before (control)", async ({ page, request }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "csv" });
    const pipelineId = await seedPipeline(page, await seedCsvSource(page, "hel2288-csv"));
    const requests = record(page);

    await walk(page, pipelineId, requests);
    console.log(`HEL2288-COUNT csv ${JSON.stringify(requests.counts(), null, 1)}`);

    expect(requests.counts()).toEqual(CSV_COUNTS);
  });
});
