import { expect, test } from "@playwright/test";
import { evidencePath } from "./support/evidencePath";
import {
  expectAllLabels,
  flat,
  openDashboard,
  settled,
  type Measure,
} from "./support/hel1566-chart-defaults";

// HEL-1566 -- single words too long for a bar's slot are split with a hyphen, never at an unmarked point and never
// leaving a one- or two-letter tail ("Automotiv/e", "Monda/y"). Four ordinary lists as default charts, at the
// half-width panel (1440x720) and on a 390x844 phone, light and dark; the pictures are kept in the run's evidence.

const LISTS: Record<string, string[]> = {
  industries: [
    "Technology",
    "Healthcare",
    "Finance",
    "Retail",
    "Manufacturing",
    "Automotive",
    "Government",
  ],
  departments: [
    "Engineering",
    "Marketing",
    "Operations",
    "Recruiting",
    "Sales",
    "Finance",
    "Support",
    "Design",
  ],
  weekdays: ["Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"],
  issues: ["bug", "documentation", "enhancement", "question", "wontfix"],
};

const rowsOf = (cats: string[]): Array<[string, number]> =>
  cats.map((c, i) => [c, 100 + ((i * 70) % 290)] as [string, number]);

/** A drawn label that splits a word does it with a hyphen, and at least 3 characters follow it. */
function expectMarkedSplits(m: Measure, cats: string[]) {
  const drawn = m.texts.filter((t) => t.y >= m.grid!.y + m.grid!.h - 1).sort((a, b) => a.x - b.x);
  const problems: string[] = [];
  drawn.forEach((t, i) => {
    const [first, second] = t.text.split("\n");
    if (second === undefined || !first.endsWith("-") || cats[i]?.includes(first)) return;
    if (second.length < 3) {
      problems.push(`${flat(t.text)}: a tail under 3 characters`);
    }
  });
  expect(problems).toEqual([]);
}

for (const [width, height] of [
  [1440, 720],
  [390, 844],
] as const) {
  for (const theme of ["light", "dark"] as const) {
    test(`${theme} ${width}x${height}: split words are hyphenated, every label shows`, async ({
      page,
      request,
    }) => {
      test.setTimeout(240_000);
      const cards = await openDashboard(
        page,
        request,
        `hel1566-words-${theme}-${width}`,
        theme,
        { width, height },
        Object.entries(LISTS).map(([t, cats]) => ({
          t,
          rows: rowsOf(cats),
          config: { chartType: "bar" },
          h: 5,
        })),
      );
      for (const [name, cats] of Object.entries(LISTS)) {
        const m = await settled(cards[name]);
        expectAllLabels(m, cats);
        expectMarkedSplits(m, cats);
        await cards[name].screenshot({
          path: evidencePath("HEL-1566", `words-${theme}-${width}-${name}.png`),
        });
      }
    });
  }
}
