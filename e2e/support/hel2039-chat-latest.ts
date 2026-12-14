import { expect, type APIRequestContext, type Page } from "@playwright/test";

import { CSRF_HEADER } from "./auth";

// HEL-2039 -- fixtures for the "assistant conversation opens at the latest message" spec. No model call: the
// conversation read is answered by a stub carrying a long transcript, and the converse route is held and fulfilled by
// the spec. Conversation creation stays real (a beta user, tier set by the spec).

const PARAGRAPH =
  "This is a fairly long sentence about a revenue dashboard so each turn wraps over several lines and the transcript " +
  "grows well past one viewport on every width the spec uses.";

interface Turn {
  role: "user" | "assistant";
  content: Array<
    | { blockType: "text"; text: string }
    | { blockType: "tool_use"; id: string; name: string; input: unknown }
    | { blockType: "tool_result"; toolUseId: string; content: string; isError: boolean }
  >;
}

export const lastMessageText = (tag: string) => `LAST-${tag}`;

/** About `pairs * 2` plain turns, then a `propose_dashboard` tool_use/tool_result pair (so `ProposalHandoff` renders
 *  under the transcript) and a final assistant message whose text is `LAST-<tag>`. */
export function buildTranscript(tag: string, pairs = 20): Turn[] {
  const turns: Turn[] = [];
  for (let i = 0; i < pairs; i += 1) {
    turns.push({
      role: "user",
      content: [{ blockType: "text", text: `${tag} question ${i}. ${PARAGRAPH}` }],
    });
    turns.push({
      role: "assistant",
      content: [{ blockType: "text", text: `${tag} answer ${i}. ${PARAGRAPH} ${PARAGRAPH}` }],
    });
  }
  const toolId = `toolu_${tag}`;
  turns.push({
    role: "assistant",
    content: [
      {
        blockType: "tool_use",
        id: toolId,
        name: "propose_dashboard",
        input: { dashboardName: `${tag} board`, panels: [] },
      },
    ],
  });
  turns.push({
    role: "user",
    content: [{ blockType: "tool_result", toolUseId: toolId, content: "{}", isError: false }],
  });
  turns.push({
    role: "assistant",
    content: [{ blockType: "text", text: lastMessageText(tag) }],
  });
  return turns;
}

/** Creates a real (empty) conversation through the API and returns its id. */
export async function createConversation(
  request: APIRequestContext,
  title: string,
): Promise<string> {
  const response = await request.post("/api/assistant-conversations", {
    headers: { [CSRF_HEADER]: "1" },
    data: { title },
  });
  expect(response.status(), "create conversation").toBe(201);
  return ((await response.json()) as { id: string }).id;
}

export interface ReadStub {
  /** Replace the transcript later reads return. */
  setTranscript(transcript: Turn[]): void;
  readonly current: () => Turn[];
}

/** Serves `GET /api/assistant-conversations/<id>` from `transcript` (every other method falls through). */
export async function stubConversationRead(
  page: Page,
  id: string,
  title: string,
  transcript: Turn[],
): Promise<ReadStub> {
  let current = transcript;
  await page.route(`**/api/assistant-conversations/${id}`, async (route) => {
    if (route.request().method() !== "GET") {
      await route.fallback();
      return;
    }
    await route.fulfill({
      status: 200,
      contentType: "application/json",
      body: JSON.stringify(detailBody(id, title, current)),
    });
  });
  return {
    setTranscript: (next) => {
      current = next;
    },
    current: () => current,
  };
}

export function detailBody(id: string, title: string, transcript: Turn[]) {
  return {
    id,
    title,
    pinned: false,
    updatedAt: new Date().toISOString(),
    transcript,
  };
}

export interface Geometry {
  container: {
    top: number;
    bottom: number;
    scrollTop: number;
    scrollHeight: number;
    clientHeight: number;
  };
  message: { top: number; bottom: number } | null;
  composer: { top: number; bottom: number } | null;
  sendCentreHit: "send" | "other" | "none";
  hitTag: string;
}

/** Rendered geometry of `.app-content` (the page scroll container), the message carrying `text`, the composer
 *  textarea and the Send button's centre hit-test. All from the live layout. */
export async function geometry(page: Page, text: string): Promise<Geometry> {
  return page.evaluate((needle) => {
    const sc = document.querySelector(".app-content") as HTMLElement;
    const cr = sc.getBoundingClientRect();
    const rect = (el: Element | null) => {
      if (!el) return null;
      const r = el.getBoundingClientRect();
      return { top: r.top, bottom: r.bottom };
    };
    const message =
      Array.from(document.querySelectorAll(".active-conversation-panel__transcript *")).filter(
        (el) => el.children.length === 0 && el.textContent?.trim() === needle,
      )[0] ?? null;
    const composer = document.querySelector("textarea[aria-label='Message']");
    const send = Array.from(document.querySelectorAll("button")).find(
      (b) => b.textContent?.trim() === "Send",
    );
    let sendCentreHit: "send" | "other" | "none" = "none";
    let hitTag = "";
    if (send) {
      const r = send.getBoundingClientRect();
      const hit = document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2);
      hitTag = hit ? `${hit.tagName}.${(hit as HTMLElement).className}` : "null";
      sendCentreHit = hit && send.contains(hit) ? "send" : "other";
    }
    return {
      container: {
        top: cr.top,
        bottom: cr.bottom,
        scrollTop: sc.scrollTop,
        scrollHeight: sc.scrollHeight,
        clientHeight: sc.clientHeight,
      },
      message: rect(message),
      composer: rect(composer),
      sendCentreHit,
      hitTag,
    };
  }, text);
}

/** True when `rect` lies inside the container's visible band (its top and bottom edges, 1 px tolerance). */
export function inView(g: Geometry, rect: { top: number; bottom: number } | null): boolean {
  if (!rect) return false;
  return rect.top >= g.container.top - 1 && rect.bottom <= g.container.bottom + 1;
}
