import { expect, test } from "@playwright/test";

import { CSRF_HEADER } from "./support/auth";
import { api } from "./support/hel1746-ask-ui";
import { CARD } from "./support/hel2043-open-over";
import { closePalette, outputRows, searchPalette } from "./support/hel2043-palette";
import {
  VIEWPORTS,
  clientNavigate,
  openProposalConversation,
  proposingTurns,
} from "./support/hel2043-proposal-card";

// HEL-2043 (skeptic-final-3, CR1): a dashboard proposal card names the Outputs it binds from the app's list of all Outputs. That
// list is read once and held, so after an apply that created one Output and renamed another, a LATER card in the same session
// said "Bound Output not found in this workspace" for the new Output and showed the old name for the renamed one -- both
// false. Opt-in with the grid (HELIO_REFRESH_MATRIX=1).

const FULL = Boolean(process.env.HELIO_REFRESH_MATRIX);

test("a dashboard card after an apply names the Output it created and the one it renamed", async ({
  page,
  request,
}) => {
  test.setTimeout(150_000);
  test.skip(!FULL, "opt-in with the full refresh grid: HELIO_REFRESH_MATRIX=1");
  const L = "card-names";
  const made = { renamed: "" };
  const world = await openProposalConversation(page, request, {
    kind: "patch",
    label: L,
    theme: "light",
    ...VIEWPORTS[1],
    prepare: async (r) => {
      const source = await api<{ id: string }>(
        r,
        "post",
        "/api/data-sources",
        {
          name: `${L} src`,
          type: "static",
          columns: [{ name: "n", type: "integer" }],
          rows: [[1], [2]],
        },
        201,
      );
      const pipeline = await api<{ id: string }>(
        r,
        "post",
        "/api/pipelines",
        { name: `${L} pipe`, roots: [{ sourceId: source.id }] },
        201,
      );
      const step = await api<{ id: string }>(
        r,
        "post",
        `/api/pipelines/${pipeline.id}/steps`,
        {
          type: "filter",
          config: { combinator: "and", conditions: [{ field: "n", operator: ">=", value: "1" }] },
        },
        201,
      );
      const old = await api<{ id: string }>(
        r,
        "post",
        `/api/pipelines/${pipeline.id}/outputs`,
        { kind: "table", name: `Old out ${L}`, config: {} },
        201,
      );
      made.renamed = old.id;
      return [
        {
          target: { kind: "output", id: old.id },
          op: "update",
          patch: { name: `Renamed out ${L}` },
        },
        {
          target: { kind: "output", parentId: pipeline.id },
          op: "create",
          patch: { kind: "table", name: `Fresh out ${L}`, nodeStepId: step.id, config: {} },
        },
      ];
    },
  });
  // The app holds the list of all Outputs before the apply (opening the palette is what loads it).
  await searchPalette(page, `Old out ${L}`);
  await expect(outputRows(page, `Old out ${L}`)).toHaveCount(1);
  await closePalette(page);

  await page.locator(CARD).getByRole("button", { name: "Apply" }).click();
  await expect(page.locator(CARD).getByText("Applied")).toBeVisible();

  const listed = (await (await request.get("/api/outputs")).json()).items as {
    id: string;
    name: string;
  }[];
  const fresh = listed.find((o) => o.name === `Fresh out ${L}`)!;
  expect(fresh).toBeTruthy();
  // The assistant now proposes a dashboard binding both (appended to the same conversation, then reached in the app: no reload).
  const input = {
    dashboardName: `Board ${L}`,
    panels: [
      {
        title: "Fresh panel",
        type: "output",
        outputId: fresh.id,
        layout: { x: 0, y: 0, w: 6, h: 4 },
      },
      {
        title: "Renamed panel",
        type: "output",
        outputId: made.renamed,
        layout: { x: 6, y: 0, w: 6, h: 4 },
      },
    ],
  };
  const turns = proposingTurns("dashboard", input).map((t) => JSON.parse(JSON.stringify(t)));
  turns[1].content[0].id = "toolu_hel2043_dashboard_second";
  turns[2].content[0].toolUseId = "toolu_hel2043_dashboard_second";
  const appended = await request.post(
    `/api/assistant-conversations/${world.conversationId}/messages`,
    {
      headers: { [CSRF_HEADER]: "1" },
      data: { turns },
    },
  );
  expect(appended.status()).toBeLessThan(300);
  await clientNavigate(page, `/dashboards/${world.dashboardId}`);
  await clientNavigate(page, "/chat");

  const card = page.locator(CARD).last();
  await expect(card.getByRole("button", { name: "Apply" })).toBeVisible();
  await expect(card.getByText(`Fresh out ${L}`)).toBeVisible();
  await expect(card.getByText(`Renamed out ${L}`)).toBeVisible();
  await expect(card.getByText(`Old out ${L}`)).toHaveCount(0);
  await expect(card.getByText(/not found/i)).toHaveCount(0);
});
