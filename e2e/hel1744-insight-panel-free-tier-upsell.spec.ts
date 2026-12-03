import { expect, test } from "@playwright/test";

import { currentUserId, registerUser } from "./support/auth";
import { loginThenIsolate } from "./support/isolateLivePage";
import { api } from "./support/hel1744-insight-panel";

// HEL-1744 -- insight authoring in the Output editor and the insight panel with citation chips, on a real build:
//   * add an insight to an existing pipeline through the sheet without typing a prompt (the POST body carries no
//     `prompt`; defaults and the pre-ticked Outputs are asserted);
//   * with a stored `ok` render (seeded through a test-only helper, support/insightSeed.ts, because HEL-1743's render
//     trigger is not merged: there is no production path that renders), the panel shows two cited sentences, each with
//     a chip; a chip opens the cited provenance popover, focus moves into it (computed style + elementFromPoint +
//     document.activeElement, not jsdom) and Escape returns focus to the chip;
//   * the public viewer opens the placed panel's provenance for a placed citation and the insight panel's own for an
//     unplaced one, and neither the page nor the public insight response carries the seeded model, tokens or cost;
//   * a free-tier pipeline owner with no render sees the upsell.
// Throwaway users are recorded by registerUser and deleted by exact id in the run's global teardown.

test("insight: a free-tier pipeline owner with no render sees the upsell", async ({
  page,
  request,
}) => {
  test.setTimeout(120_000);
  await page.setViewportSize({ width: 1280, height: 800 });
  const credentials = await registerUser(request, {
    prefix: "hel1744",
    label: "free",
    displayName: "HEL-1744",
    logEmail: false,
  });
  console.log(`[HEL-1744 e2e] created free user ${await currentUserId(request)}`);
  await loginThenIsolate(page, credentials);
  const source = await api<{ id: string }>(
    request,
    "post",
    "/api/data-sources",
    {
      name: "HEL-1744 free orders",
      type: "static",
      columns: [{ name: "amount", type: "integer" }],
      rows: [[1], [2]],
    },
    201,
  );
  const pipeline = await api<{ id: string }>(
    request,
    "post",
    "/api/pipelines",
    { name: "HEL-1744 free pipeline", roots: [{ sourceId: source.id }] },
    201,
  );
  const insight = await api<{ id: string }>(
    request,
    "post",
    `/api/pipelines/${pipeline.id}/outputs`,
    { kind: "insight", name: "Free insight", config: {} },
    201,
  );
  const dashboard = await api<{ id: string }>(
    request,
    "post",
    "/api/dashboards",
    { name: "HEL-1744 free board" },
    201,
  );
  await api(
    request,
    "post",
    "/api/panels",
    {
      dashboardId: dashboard.id,
      title: "Insight",
      type: "output",
      config: { outputId: insight.id },
    },
    201,
  );
  await page.goto(`/dashboards/${dashboard.id}`);
  await expect(page.getByText("Insights render on the beta plan.")).toBeVisible({
    timeout: 20_000,
  });
  await expect(page.getByRole("link", { name: /beta access/i })).toBeVisible();
});
