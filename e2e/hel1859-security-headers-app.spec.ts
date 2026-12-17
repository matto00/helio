import { expect, test, type APIRequestContext } from "@playwright/test";

import { registerUser } from "./support/auth";
import { recordViolations, settle } from "./support/cspViolations";
import { waitForPanelGrid } from "./support/panelGridReady";

// HEL-1859 D7 -- the signed-in app on the production build raises no content-policy violation: a dashboard with every
// panel kind (chart tooltip hovered, a remote https image, a data: image, markdown), a panel drag and resize, the pipeline
// editor, sources, connectors, chat, settings and the MCP consent page; and the service worker (opted in) re-fetches a
// font under the policy. Remote images are answered by a route on a `.example.test` host: nothing leaves the machine.
// The `prod-build` project blocks service workers; the worker test opts in and first asserts the worker controls the page.

const CSRF = { "X-Helio-Requested-With": "1" };
const PNG = Buffer.from(
  "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==",
  "base64",
);
const DATA_PNG = `data:image/png;base64,${PNG.toString("base64")}`;

async function post<T>(request: APIRequestContext, url: string, data: unknown): Promise<T> {
  const res = await request.post(url, { data, headers: CSRF });
  expect(res.status(), `${url}: ${await res.text()}`).toBeLessThan(300);
  return (await res.json()) as T;
}

async function seed(request: APIRequestContext) {
  const source = await post<{ id: string }>(request, "/api/data-sources", {
    name: "HEL-1859 sales",
    type: "static",
    columns: [
      { name: "region", type: "string" },
      { name: "amount", type: "integer" },
    ],
    rows: [
      ["east", 8],
      ["west", 9],
      ["north", 4],
    ],
  });
  const pipeline = await post<{ id: string }>(request, "/api/pipelines", {
    name: "HEL-1859 pipeline",
    roots: [{ sourceId: source.id }],
  });
  const output = (kind: string, name: string, config: unknown) =>
    post<{ id: string }>(request, `/api/pipelines/${pipeline.id}/outputs`, { kind, name, config });
  const table = await output("table", "HEL-1859 table", {});
  const chart = await output("chart", "HEL-1859 chart", {
    chartType: "bar",
    fieldMapping: { xAxis: "region", yAxis: "amount" },
  });
  await post(request, `/api/pipelines/${pipeline.id}/run`, {});
  const dashboard = await post<{ id: string }>(request, "/api/dashboards", {
    name: "HEL-1859 board",
  });
  const panel = (title: string, type: string, config: unknown) =>
    post(request, "/api/panels", { dashboardId: dashboard.id, title, type, config });
  await panel("Table", "output", { outputId: table.id });
  await panel("Chart", "output", { outputId: chart.id });
  await panel("Notes", "markdown", {
    content: `# Notes\n\n![remote](https://img.example.test/m.png)\n\n![inline](${DATA_PNG})\n\n**bold** and \`code\``,
  });
  await panel("Picture", "image", {
    imageUrl: "https://img.example.test/p.png",
    imageFit: "cover",
  });
  await panel("Plain", "text", { content: "plain text" });
  return { dashboardId: dashboard.id, pipelineId: pipeline.id, sourceId: source.id };
}

test.describe("HEL-1859 the signed-in app under the content policy", () => {
  test("the app walk raises no violation", { tag: "@prod-build" }, async ({ page }) => {
    test.setTimeout(150_000);
    await page.route("https://img.example.test/**", (route) =>
      route.fulfill({ status: 200, contentType: "image/png", body: PNG }),
    );
    const rec = await recordViolations(page);
    await registerUser(page.request, {
      prefix: "hel1859",
      displayName: "HEL-1859",
      logEmail: false,
    });
    const ids = await seed(page.request);

    const visit = async (url: string) => {
      await page.goto(url);
      await settle(page);
      rec.expectNone(url);
    };
    await visit("/home");
    await visit("/pipelines");
    await visit(`/pipelines/${ids.pipelineId}`);
    await visit("/sources");
    await visit(`/sources/${ids.sourceId}`);
    await visit("/connectors");
    await visit("/chat");
    await visit("/settings");
    await visit("/connect/mcp");

    await page.goto(`/dashboards/${ids.dashboardId}`);
    await waitForPanelGrid(page, 5);
    await settle(page);
    rec.expectNone("the dashboard");
    // The chart tooltip is written through innerHTML with an inline style.
    const canvas = page.locator("canvas").first();
    await expect(canvas).toBeVisible();
    const box = (await canvas.boundingBox())!;
    await page.mouse.move(box.x + box.width / 3, box.y + box.height / 2, { steps: 5 });
    await page.mouse.move(box.x + box.width / 2, box.y + box.height / 2, { steps: 5 });
    await page.waitForTimeout(500);
    rec.expectNone("the chart tooltip");
    // A panel drag and a resize create react-draggable's style element.
    await page.getByRole("button", { name: "Edit layout" }).click();
    const handle = page.locator(".panel-grid-card__handle").first();
    const hb = (await handle.boundingBox())!;
    await page.mouse.move(hb.x + hb.width / 2, hb.y + hb.height / 2);
    await page.mouse.down();
    await page.mouse.move(hb.x + hb.width / 2 + 120, hb.y + hb.height / 2 + 40, { steps: 8 });
    await page.mouse.up();
    const rh = (await page.locator(".react-resizable-handle").first().boundingBox())!;
    await page.mouse.move(rh.x + rh.width / 2, rh.y + rh.height / 2);
    await page.mouse.down();
    await page.mouse.move(rh.x + rh.width / 2 + 60, rh.y + rh.height / 2 + 40, { steps: 8 });
    await page.mouse.up();
    await page.waitForTimeout(300);
    rec.expectNone("a panel drag and resize");
  });

  test.describe("service worker", () => {
    test.use({ serviceWorkers: "allow" });

    test(
      "the worker controls the page, re-fetches a font and a token page still comes from the network",
      { tag: "@prod-build" },
      async ({ page, context }) => {
        test.setTimeout(90_000);
        const workerMessages: string[] = [];
        context.on("console", (m) => {
          if (/content security policy|refused to/i.test(m.text())) workerMessages.push(m.text());
        });
        const rec = await recordViolations(page);
        await registerUser(page.request, {
          prefix: "hel1859",
          label: "sw",
          displayName: "HEL-1859",
          logEmail: false,
        });
        await page.goto("/home");
        await page.evaluate(() => navigator.serviceWorker.ready.then(() => undefined));
        await page.reload();
        await expect
          .poll(() => page.evaluate(() => navigator.serviceWorker.controller !== null), {
            message: "the worker controls the page",
          })
          .toBe(true);
        // A font stylesheet fetched from the page goes through the worker's runtime caching (StaleWhileRevalidate).
        // The app's own stylesheet URL: the e2e fonts fixtures hold exactly the URLs the app requests.
        // A new stylesheet link for it is answered through the worker, whose own fetch is governed by the worker script's policy.
        const loaded = await page.evaluate(
          () =>
            new Promise<string>((resolve) => {
              const known = document.querySelector<HTMLLinkElement>(
                'link[rel="stylesheet"][href*="fonts.googleapis.com"]',
              );
              if (!known) return resolve("no font link");
              const link = document.createElement("link");
              link.rel = "stylesheet";
              link.href = known.href;
              link.onload = () => resolve("load");
              link.onerror = () => resolve("error");
              document.head.append(link);
            }),
        );
        expect(loaded).not.toBe("no font link");
        await settle(page);
        rec.expectNone("a page controlled by the worker");
        expect(workerMessages, "no policy message from the page or the worker").toEqual([]);

        // A token page is answered by the network (denylist), so the header is the host's, not a precached copy's.
        const responses: string[] = [];
        page.on("response", (r) => {
          if (new URL(r.url()).pathname === "/verify-email" && r.request().isNavigationRequest())
            responses.push(r.headers()["referrer-policy"] ?? "none");
        });
        await page.goto("/verify-email#token=t0k3n");
        await settle(page);
        expect(responses).toEqual(["no-referrer"]);
        // An ordinary route is still answered by the worker (the precached shell).
        const fromWorker = new Promise<boolean>((resolve) =>
          page.on("response", (r) => {
            if (new URL(r.url()).pathname === "/settings" && r.request().isNavigationRequest())
              resolve(r.fromServiceWorker());
          }),
        );
        await page.goto("/settings");
        expect(await fromWorker).toBe(true);
      },
    );
  });
});
