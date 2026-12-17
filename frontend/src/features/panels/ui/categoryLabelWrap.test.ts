import { charWidth, widthOf, wrapCategoryLabel } from "./categoryLabelWrap";

describe("charWidth", () => {
  it("counts a private-use character as one, and Hangul and CJK compatibility characters as two", () => {
    expect(charWidth("")).toBe(1);
    expect(charWidth("힤")).toBe(1);
    expect(charWidth("가")).toBe(2);
    expect(charWidth("豈")).toBe(2);
    expect(charWidth("﫿")).toBe(2);
    expect(charWidth("a")).toBe(1);
  });
});

// Fixed expected strings captured from the code before hyphenation (9e70c79ad), for names where no single word is
// split: these must not change.
const UNCHANGED: Array<[string, number, string]> = [
  ["POST /checkout", 9, "POST\n/checkout"],
  ["POST /checkout", 14, "POST /checkout"],
  ["GET /dashboards", 11, "GET\n/dashboards"],
  ["GET /dashboards", 15, "GET /dashboards"],
  ["Northern POST region", 8, "Northern\nPOST re…"],
  ["Northern POST region", 10, "Northern\nPOST regi…"],
  ["Customer Engineering", 11, "Customer\nEngineering"],
  ["Customer Engineering", 8, "Customer\nEnginee…"],
  ["web-server_log/errors", 8, "web-\nserver_…"],
  ["web-server_log/errors", 6, "web-\nserve…"],
  ["Quarterly revenue by customer", 9, "Quarterly\nrevenue…"],
  ["north east south west region", 7, "north\neast s…"],
  ["PATCH /habits", 7, "PATCH\n/habits"],
  ["DELETE /session", 8, "DELETE\n/session"],
  ["a b c d e f g h i j", 5, "a b c\nd e…"],
  ["Sales  Region", 7, "Sales\nRegion"],
  ["POST /login", 5, "POST\n/log…"],
  ["GET /feed", 5, "GET\n/feed"],
  ["one two three four five six", 6, "one\ntwo t…"],
  ["Plain", 5, "Plain"],
  ["Q1 2026 results summary text", 8, "Q1 2026\nresults…"],
];

describe("names without a split word wrap as before", () => {
  it.each(UNCHANGED)("%j at %d characters a line", (label, perLine, expected) => {
    expect(wrapCategoryLabel(label, perLine, 2)).toBe(expected);
  });
});

describe("a word that must be split is hyphenated", () => {
  it.each([
    ["Automotive", 9, "Automot-\nive"],
    ["Monday", 5, "Mon-\nday"],
    ["Engineering", 6, "Engin-\neering"],
    ["enhancement", 10, "enhancem-\nent"],
    ["Healthcare", 9, "Healthc-\nare"],
    ["Operations", 8, "Operati-\nons"],
  ])("%j at %d characters a line", (label, perLine, expected) => {
    expect(wrapCategoryLabel(label, perLine, 2)).toBe(expected);
  });

  it("splits the word inside a name, and keeps the words that fit whole", () => {
    expect(wrapCategoryLabel("/checkout", 6, 2)).toBe("/chec-\nkout");
    expect(wrapCategoryLabel("GET /dashboards", 10, 2)).toBe("GET\n/dashboar…");
    expect(wrapCategoryLabel("Customer Engineering", 9, 2)).toBe("Customer\nEngineer…");
  });

  it("ends in an ellipsis when the word needs more than two lines", () => {
    expect(wrapCategoryLabel("Internationalization", 6, 2)).toBe("Inter-\nnatio…");
  });
});

describe("a break with no hyphen possible", () => {
  it("shortens a run of digits with an ellipsis", () => {
    expect(wrapCategoryLabel("1234567890123", 8, 2)).toBe("1234567…");
    expect(wrapCategoryLabel("Order 123456789", 8, 2)).toBe("Order\n1234567…");
  });

  it("does not put a hyphen into CJK text", () => {
    expect(wrapCategoryLabel("日本語日本語日本語", 6, 2)).not.toContain("-");
  });

  it("uses one line with an ellipsis when the limits cannot all be met", () => {
    expect(wrapCategoryLabel("abcdef", 3, 2)).toBe("ab…");
  });
});

// The label lists of the live panels (industries and departments at half width, weekdays and issue labels on a phone)
// at the characters a line they get there.
const LISTS: Array<[string, string[], number[]]> = [
  [
    "industries",
    ["Technology", "Healthcare", "Finance", "Retail", "Manufacturing", "Automotive", "Government"],
    [7, 8, 9, 10],
  ],
  [
    "departments",
    [
      "Engineering",
      "Marketing",
      "Operations",
      "Recruiting",
      "Sales",
      "Finance",
      "Support",
      "Design",
    ],
    [6, 7, 8, 9],
  ],
  [
    "weekdays",
    ["Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday"],
    [5, 6],
  ],
  ["issue labels", ["bug", "enhancement", "documentation", "question", "duplicate"], [8, 9, 10]],
];

describe.each(LISTS)("%s", (_name, labels, limits) => {
  it.each(limits)("at %d characters a line: marked breaks only, no short tail", (perLine) => {
    const violations: string[] = [];
    for (const label of labels) {
      const out = wrapCategoryLabel(label, perLine, 2);
      const lines = out.split("\n");
      const bad = (why: string) => violations.push(`${label} -> ${JSON.stringify(out)}: ${why}`);
      if (lines.length > 2) bad("more than two lines");
      if (lines.some((line) => widthOf(line) > perLine)) bad("a line over the limit");
      if (lines.length < 2) continue;
      const [first, second] = lines;
      // Every label here is one word, so a second line means the word was split: only with a hyphen, and at least 3
      // characters follow it (the ellipsis counts).
      if (!first.endsWith("-")) bad("an unmarked break");
      if (second.length < 3) bad("a tail under 3 characters");
      if (!label.startsWith(first.slice(0, -1))) bad("the first line is not the start of the word");
    }
    expect(violations).toEqual([]);
  });
});
