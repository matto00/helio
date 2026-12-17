// HEL-2043 -- fixtures for the in-conversation proposal card specs. No model call: a real conversation is created through
// the API and its transcript (a proposing turn) is appended with POST /api/assistant-conversations/:id/messages, so the
// card, the apply/reject routes, the recorded outcome and the refresh all run against the real backend.
import { expect, type APIRequestContext, type Page } from "@playwright/test";

import { CSRF_HEADER, currentUserId, registerUser } from "./auth";
import { evidencePath } from "./evidencePath";
import { seedWorld } from "./hel1746-ask-ui";
import { patchEdits, type EditExtras, type EditMode } from "./hel2043-patch-edits";
import type { WorldIds } from "./hel2043-matrix-rows";
import { createConversation } from "./hel2039-chat-latest";
import { setUserTierForTest } from "./historySeed";
import { loginThenIsolate } from "./isolateLivePage";

export const VIEWPORTS = [
  { width: 390, height: 844 },
  { width: 1280, height: 800 },
] as const;
export const THEMES = ["light", "dark"] as const;
export type Theme = (typeof THEMES)[number];

export const MISSING_OUTPUT_ID = "00000000-0000-4000-8000-00000000dead";
export const PROPOSAL_ID = "33333333-3333-4333-8333-333333333333";

type Kind = "dashboard" | "patch";

const TOOL: Record<Kind, string> = { dashboard: "propose_dashboard", patch: "propose_patch_set" };

/** Turns of one proposing exchange; the patch set's tool_result carries the server-minted-style `proposalId`. */
export function proposingTurns(kind: Kind, input: unknown) {
  const id = `toolu_hel2043_${kind}`;
  return [
    { role: "user", content: [{ blockType: "text", text: "Please propose a change" }] },
    { role: "assistant", content: [{ blockType: "tool_use", id, name: TOOL[kind], input }] },
    {
      role: "user",
      content: [
        {
          blockType: "tool_result",
          toolUseId: id,
          content: kind === "patch" ? JSON.stringify({ proposalId: PROPOSAL_ID }) : "{}",
          isError: false,
        },
      ],
    },
    { role: "assistant", content: [{ blockType: "text", text: "Here is the proposal." }] },
  ];
}

export interface CardWorld {
  conversationId: string;
  dashboardId: string;
  dashboardName: string;
  panelId: string;
  outputId: string;
  /** What a patch set built with `edits` deletes or creates (names to look for in the app). */
  extras: EditExtras;
}

export interface SetupOptions {
  kind: Kind;
  label: string;
  theme: Theme;
  width: number;
  height: number;
  /** Dashboard kind: add a second panel bound to an Output that does not exist (a prewrite refusal). */
  badBinding?: boolean;
  /** Dashboard kind: this many more valid panels, so the proposal is taller than the viewport (the log scrolls). */
  extraPanels?: number;
  /** Patch kind: apply deletes or a panel create plus delete instead of the panel rename. */
  edits?: EditMode;
  /** Open the dashboard first (so the app has it loaded), then reach the conversation by in-app navigation. */
  startOnDashboard?: boolean;
  /** Open this app path first (the list a delete will change), then reach the conversation by in-app navigation. */
  startAt?: string | (() => string);
  /** Patch kind: build the patch set's edits from the seeded world (the refresh matrix rows). */
  prepare?: (request: APIRequestContext, world: WorldIds) => Promise<unknown[]>;
}

/** An in-app (client-side) navigation: no reload, so the Redux store and the loaded dashboard survive it. */
export async function clientNavigate(page: Page, path: string) {
  await page.evaluate((to) => {
    window.history.pushState({}, "", to);
    window.dispatchEvent(new PopStateEvent("popstate"));
  }, path);
}

export const dashboardToolUseId = "toolu_hel2043_dashboard";

/** Registers a beta user, seeds a world and a conversation holding one proposal, opens `/chat`, returns the ids. */
export async function openProposalConversation(
  page: Page,
  request: APIRequestContext,
  options: SetupOptions,
): Promise<CardWorld> {
  const credentials = await registerUser(request, {
    prefix: "hel2043",
    label: options.label.replace(/[^a-z0-9]+/gi, "-"),
    displayName: "HEL-2043",
    logEmail: false,
  });
  setUserTierForTest(await currentUserId(request), "beta");
  const world = await seedWorld(request, `hel2043 ${options.label}`);
  const dashboardName = `HEL-2043 board ${options.label}`;
  const panels: unknown[] = [
    {
      title: "Orders table",
      type: "output",
      outputId: world.output1,
      layout: { x: 0, y: 0, w: 6, h: 4 },
    },
  ];
  for (let i = 0; i < (options.extraPanels ?? 0); i += 1) {
    panels.push({
      title: `Extra panel ${i + 1}`,
      type: "output",
      outputId: world.output1,
      layout: { x: 0, y: 4 + i * 4, w: 6, h: 4 },
    });
  }
  if (options.badBinding) {
    panels.push({
      title: "Broken panel",
      type: "output",
      outputId: MISSING_OUTPUT_ID,
      layout: { x: 6, y: 0, w: 6, h: 4 },
    });
  }
  const prepared = options.prepare ? await options.prepare(request, world) : undefined;
  const edited = prepared
    ? { input: { summary: "Matrix edit", edits: prepared }, extras: {} as EditExtras }
    : options.edits
      ? await patchEdits(request, world, options.edits, options.label.replace(/[^a-z0-9]+/gi, "-"))
      : undefined;
  const input =
    options.kind === "dashboard"
      ? { dashboardName, panels }
      : (edited?.input ?? {
          summary: "Rename the panel",
          edits: [
            {
              target: { kind: "panel", id: world.panelIds[0] },
              op: "update",
              patch: { title: `Renamed ${options.label}` },
            },
          ],
        });
  const conversationId = await createConversation(request, `HEL-2043 ${options.label}`);
  const appended = await request.post(`/api/assistant-conversations/${conversationId}/messages`, {
    headers: { [CSRF_HEADER]: "1" },
    data: { turns: proposingTurns(options.kind, input) },
  });
  expect(appended.status(), `append turns: ${await appended.text()}`).toBeLessThan(300);

  await loginThenIsolate(page, credentials);
  await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), options.theme);
  await page.setViewportSize({ width: options.width, height: options.height });
  if (options.startAt) {
    // Load the list the patch set will change, so the app holds it before the apply; wait until it shows the target.
    await page.goto(typeof options.startAt === "function" ? options.startAt() : options.startAt);
    const doomed = edited?.extras.doomedName;
    if (doomed)
      await expect(
        page.locator("a, button:not([role=option])", { hasText: doomed }).first(),
      ).toBeVisible();
    await clientNavigate(page, "/chat");
  } else if (options.startOnDashboard) {
    await page.goto(`/dashboards/${world.dashboardId}`);
    await expect(page.getByText("Orders", { exact: true }).first()).toBeVisible();
    await clientNavigate(page, "/chat");
  } else {
    await page.goto("/chat");
  }
  return {
    conversationId,
    dashboardId: world.dashboardId,
    dashboardName,
    panelId: world.panelIds[0],
    outputId: world.output1,
    extras: edited?.extras ?? {},
  };
}

/** No horizontal overflow of the page and a card that fits the viewport. */
export async function expectNoOverflow(page: Page) {
  const overflow = await page.evaluate(() => ({
    page: document.documentElement.scrollWidth - document.documentElement.clientWidth,
    card:
      (document.querySelector(".proposal-card") as HTMLElement | null)?.getBoundingClientRect()
        .right ?? 0,
    viewport: window.innerWidth,
  }));
  expect(overflow.page).toBeLessThanOrEqual(0);
  expect(overflow.card).toBeLessThanOrEqual(overflow.viewport);
}

export async function shot(page: Page, name: string) {
  await page.screenshot({ path: evidencePath("HEL-2043", `${name}.png`) });
}

/** Counts POSTs to the apply route of this page's conversation (for "never re-sent" assertions). */
export function countApplies(page: Page): () => number {
  let n = 0;
  page.on("request", (req) => {
    if (req.method() === "POST" && /\/proposals\/[^/]+\/apply$/.test(req.url())) n += 1;
  });
  return () => n;
}
