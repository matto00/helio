import { expect, test, type Route } from "@playwright/test";
import { recordRegisteredUser } from "./support/userCleanup";

// HEL-1643 (design D6) — the pipeline editor's run chip must not freeze on "Running…" when the run-events stream
// drops mid-run. The run POST is HELD, so redux stays `queued` and only the stream can say anything about the run.
// The first run-events request is fulfilled with one `running` event and then ends cleanly (a drop with no terminal
// event); every later one goes to the real backend. Asserts, in order:
//   1. the chip reads "Running… (reconnecting)" with the reconnecting accessible name;
//   2. once the REAL second stream is open — still before the POST is released — the chip reads "Running…" with no
//      marker and the plain accessible name. Redux is still `queued`, so only the reconnected stream can do this:
//      it proves a reconnect clears the stale state end to end;
//   3. after the held POST is released the chip settles on the terminal label (this last step proves only that the
//      chip settles; the record reconcile and onTerminal dedup are proven by the jest cases).
// The fulfilled first stream never reaches the Vite proxy; the `route.continue()`d reconnect goes through it (which is
// why the opening comment frame matters: the proxy forwards headers only with the first body byte). The proxy's own
// abort fix has probe evidence.

const CSRF = { "X-Helio-Requested-With": "1" };
const PASSWORD = "correcthorsebattery1";

test("a dropped run-events stream shows 'reconnecting', a reconnect clears it, and the chip settles", async ({
  page,
}) => {
  const stamp = `${Date.now()}-${Math.floor(Math.random() * 100000)}`;
  const request = page.request;

  const reg = await request.post("/api/auth/register", {
    data: { email: `hel1643-${stamp}@example.com`, password: PASSWORD, displayName: "HEL-1643" },
    headers: CSRF,
  });
  await recordRegisteredUser(reg);
  expect(reg.status()).toBe(201);

  const source = (await (
    await request.post("/api/data-sources", {
      data: {
        name: `HEL-1643 source ${stamp}`,
        type: "static",
        columns: [{ name: "amount", type: "integer" }],
        rows: [[10], [20], [30]],
      },
      headers: CSRF,
    })
  ).json()) as { id: string };
  const pipeline = (await (
    await request.post("/api/pipelines", {
      data: { name: `HEL-1643 pipeline ${stamp}`, roots: [{ sourceId: source.id }] },
      headers: CSRF,
    })
  ).json()) as { id: string };

  let runEventsRequests = 0;
  await page.route(`**/api/pipelines/${pipeline.id}/run-events`, async (route) => {
    runEventsRequests += 1;
    if (runEventsRequests === 1) {
      // One non-terminal event, then a clean end: a drop mid-run.
      await route.fulfill({
        status: 200,
        contentType: "text/event-stream",
        body: `event: run-status\ndata: ${JSON.stringify({ status: "running", runId: "00000000-0000-0000-0000-000000001643" })}\n\n`,
      });
      return;
    }
    await route.continue();
  });

  let releaseRun!: () => void;
  const runReleased = new Promise<void>((resolve) => (releaseRun = resolve));
  let heldRun: Route | undefined;
  await page.route(`**/api/pipelines/${pipeline.id}/run`, async (route) => {
    if (route.request().method() !== "POST") return route.continue();
    heldRun = route;
    await runReleased;
    await route.continue();
  });

  await page.goto(`/pipelines/${pipeline.id}`);
  const chip = page.locator(".spine-header__run-status");
  // The second run-events response (the real reconnect through the proxy), not the fulfilled first one.
  const realStream = page.waitForResponse(
    (r) => r.url().includes(`/api/pipelines/${pipeline.id}/run-events`) && runEventsRequests >= 2,
  );
  await page.getByRole("button", { name: "Run pipeline" }).click();

  // 1. Stream dropped mid-run: visible stale state, not a frozen "Running…".
  await expect(chip).toHaveText("Running… (reconnecting)");
  await expect(chip).toHaveAttribute(
    "aria-label",
    "Run status: running, live updates reconnecting",
  );

  // 2. The reconnect (1 s backoff) reaches the real backend; the held POST keeps redux at `queued`.
  expect((await realStream).status()).toBe(200);
  await expect(chip).toHaveText("Running…");
  await expect(chip).toHaveAttribute("aria-label", "Run status: running");
  expect(heldRun, "the run POST is still held").toBeDefined();

  // 3. Release the run; the chip settles on a terminal label.
  releaseRun();
  await expect(chip).toHaveText(/Snapshot replaced/);
  expect(runEventsRequests).toBeGreaterThanOrEqual(2);
});
