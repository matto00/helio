import type { Page } from "@playwright/test";

// HEL-2040 -- fixtures and measurements for the assistant-reply markdown spec. No model call: the conversation read is a
// stub (support/hel2039-chat-latest.ts) whose assistant turns carry the markdown below.

/** Unique, non-resolving hosts so a request for the reply's image or raw `<img src>` is attributable to this spec. */
export const MD_IMAGE_URL = "https://hel2040-md-image.example.test/x.png";
export const RAW_IMAGE_URL = "https://hel2040-raw-img.example.test/y.png";

export const RICH_REPLY = [
  "## Heading two",
  "",
  "- bullet one",
  "- bullet two",
  "",
  "1. first",
  "2. second",
  "",
  "**bold words** and *italic words* and `inline code`.",
  "",
  "```",
  "const answer = 42;",
  "```",
  "",
  "[safe link](https://example.com) and [bad link](javascript:alert(1)).",
  "",
  "| col a | col b |",
  "| ----- | ----- |",
  "| cell 1 | cell 2 |",
  "",
  `![chart alt](${MD_IMAGE_URL})`,
].join("\n");

export const RAW_HTML_REPLY = `Raw tag follows: <img src="${RAW_IMAGE_URL}" onerror="alert(1)"> after`;

const TOKEN = "WIDETOKEN-ABCDEFGHIJ";

/** A code block with a 300-character line and a 12-column table whose cells each hold an unbroken ~20-char token. */
export const WIDE_REPLY = [
  "```",
  "x".repeat(300),
  "```",
  "",
  `| ${Array.from({ length: 12 }, (_, i) => `h${i}`).join(" | ")} |`,
  `| ${Array.from({ length: 12 }, () => "---").join(" | ")} |`,
  `| ${Array.from({ length: 12 }, () => TOKEN).join(" | ")} |`,
  "",
  `${MD_IMAGE_URL} ![wide](${MD_IMAGE_URL}) <img src="${RAW_IMAGE_URL}">`,
].join("\n");

export const SOFT_BREAK_REPLY = "line one\nline two";

export const BLOCK_REPLY = [
  "## A heading",
  "A paragraph straight after it.",
  "",
  "- loose one",
  "",
  "- loose two",
  "",
  "A paragraph between the lists.",
  "",
  "- tight parent",
  "  - tight child a",
  "  - tight child b",
].join("\n");

export function turns(reply: string, last = "LAST-MD") {
  return [
    { role: "user" as const, content: [{ blockType: "text" as const, text: "a question" }] },
    { role: "assistant" as const, content: [{ blockType: "text" as const, text: reply }] },
    { role: "assistant" as const, content: [{ blockType: "text" as const, text: last }] },
  ];
}

export interface WideMeasure {
  preScrolls: boolean;
  tableScrolls: boolean;
  scrollerClass: boolean;
  bubbleRight: number;
  transcriptRight: number;
  pageOverflow: number;
}

export async function measureWide(page: Page): Promise<WideMeasure> {
  return page.evaluate(() => {
    const root = document.querySelector(".message-turn__markdown") as HTMLElement;
    const pre = root.querySelector("pre") as HTMLElement;
    const scroller = root.querySelector(".message-turn__table-scroll") as HTMLElement | null;
    const bubble = root.closest(".message-turn") as HTMLElement;
    const transcript = document.querySelector(
      ".active-conversation-panel__transcript",
    ) as HTMLElement;
    return {
      preScrolls: pre.scrollWidth > pre.clientWidth,
      tableScrolls: !!scroller && scroller.scrollWidth > scroller.clientWidth,
      scrollerClass: !!scroller,
      bubbleRight: bubble.getBoundingClientRect().right,
      transcriptRight: transcript.getBoundingClientRect().right,
      pageOverflow: document.documentElement.scrollWidth - window.innerWidth,
    };
  });
}

/** Distinct row tops (rounded) of the text of the first element matching `selector`, via a Range per text node. */
export async function rowTops(page: Page, selector: string): Promise<number[]> {
  return page.evaluate((sel) => {
    const el = document.querySelector(sel) as HTMLElement;
    const tops = new Set<number>();
    const walker = document.createTreeWalker(el, NodeFilter.SHOW_TEXT);
    for (let n = walker.nextNode(); n; n = walker.nextNode()) {
      const range = document.createRange();
      range.selectNodeContents(n);
      for (const r of Array.from(range.getClientRects())) tops.add(Math.round(r.top));
    }
    return Array.from(tops).sort((a, b) => a - b);
  }, selector);
}

export interface GapMeasure {
  gaps: Array<{ what: string; gap: number }>;
  limit: number;
}

/** Gaps between consecutive blocks of the rendered reply: heading -> paragraph, loose list items, a tight parent's text
 *  -> its nested list. A blank line adds about one line-height; the limit is half a line plus the largest block margin. */
export async function measureGaps(page: Page): Promise<GapMeasure> {
  return page.evaluate(() => {
    const root = document.querySelector(".message-turn__markdown") as HTMLElement;
    const lineHeight = parseFloat(getComputedStyle(root).lineHeight);
    const gaps: Array<{ what: string; gap: number }> = [];
    let maxMargin = 0;
    for (const el of Array.from(root.querySelectorAll("h1,h2,h3,p,ul,ol,li"))) {
      const cs = getComputedStyle(el);
      maxMargin = Math.max(
        maxMargin,
        parseFloat(cs.marginTop) || 0,
        parseFloat(cs.marginBottom) || 0,
      );
    }
    const kids = Array.from(root.children) as HTMLElement[];
    for (let i = 1; i < kids.length; i += 1) {
      gaps.push({
        what: `${kids[i - 1].tagName}->${kids[i].tagName}`,
        gap: kids[i].getBoundingClientRect().top - kids[i - 1].getBoundingClientRect().bottom,
      });
    }
    for (const li of Array.from(root.querySelectorAll("li + li")) as HTMLElement[]) {
      const prev = li.previousElementSibling as HTMLElement;
      gaps.push({
        what: `li->li in ${li.parentElement?.className || li.parentElement?.tagName}`,
        gap: li.getBoundingClientRect().top - prev.getBoundingClientRect().bottom,
      });
    }
    const nested = root.querySelector("li > ul") as HTMLElement | null;
    if (nested) {
      const li = nested.parentElement as HTMLElement;
      const range = document.createRange();
      const label = Array.from(li.childNodes).find(
        (n) => n.nodeType === Node.TEXT_NODE && (n.textContent ?? "").trim() !== "",
      ) as Node;
      range.selectNodeContents(label);
      const rects = Array.from(range.getClientRects());
      const bottom = Math.max(...rects.map((r) => r.bottom));
      gaps.push({
        what: "tight parent text->nested list",
        gap: nested.getBoundingClientRect().top - bottom,
      });
    }
    return { gaps, limit: lineHeight * 0.5 + maxMargin };
  });
}
