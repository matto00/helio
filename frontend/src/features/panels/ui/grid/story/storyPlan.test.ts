import type { Panel } from "../../../types/panel";
import {
  applicableStoryArrangements,
  autoStoryArrangement,
  effectiveStoryArrangement,
  planStory,
  storyRole,
  type StoryRole,
} from "./storyPlan";

const p = (type: Panel["type"]) => ({ type }) as unknown as Panel;
const m = (id: string, role: StoryRole) => ({ id, role });

describe("storyRole", () => {
  it("maps panel types and Output kinds to roles", () => {
    expect(storyRole(p("image"))).toBe("media");
    expect(storyRole(p("markdown"))).toBe("text");
    expect(storyRole(p("output"), "metric")).toBe("metric");
    expect(storyRole(p("output"), "chart")).toBe("chart");
    expect(storyRole(p("output"), "insight")).toBe("text");
    expect(storyRole(p("output"), "collection")).toBe("table");
  });
  it("an Output whose kind is not loaded yet, a form and a divider are 'other'", () => {
    expect(storyRole(p("output"))).toBe("other");
    expect(storyRole(p("form"))).toBe("other");
    expect(storyRole(p("divider"))).toBe("other");
  });
});

describe("planStory", () => {
  it("metric + chart (Revenue): the metric is a headline strip above the chart, no media presets", () => {
    expect(planStory([m("chart", "chart"), m("kpi", "metric")])).toEqual({
      media: [],
      sections: [
        { kind: "metrics", ids: ["kpi"] },
        { kind: "member", id: "chart", role: "chart" },
      ],
      arrangements: ["stack"],
    });
  });

  it("chart + table (Regions): one pair, chart first, whatever the reading order", () => {
    expect(planStory([m("t", "table"), m("c", "chart")]).sections).toEqual([
      { kind: "pair", chart: "c", table: "t" },
    ]);
  });

  it("two metrics + text (Orders): one strip of both metrics in reading order, then the text", () => {
    expect(planStory([m("k1", "metric"), m("note", "text"), m("k2", "metric")]).sections).toEqual([
      { kind: "metrics", ids: ["k1", "k2"] },
      { kind: "member", id: "note", role: "text" },
    ]);
  });

  it("table + text (Top products): no pair, no strip; members by role rank", () => {
    expect(planStory([m("t", "table"), m("note", "text")]).sections).toEqual([
      { kind: "member", id: "note", role: "text" },
      { kind: "member", id: "t", role: "table" },
    ]);
  });

  it("pairs only the first chart and first table; the rest follow by rank", () => {
    const plan = planStory([
      m("c1", "chart"),
      m("t1", "table"),
      m("c2", "chart"),
      m("t2", "table"),
      m("x", "other"),
    ]);
    expect(plan.sections).toEqual([
      { kind: "pair", chart: "c1", table: "t1" },
      { kind: "member", id: "c2", role: "chart" },
      { kind: "member", id: "t2", role: "table" },
      { kind: "member", id: "x", role: "other" },
    ]);
  });

  it("image + text (News): media slot plus text, and every arrangement applies", () => {
    expect(planStory([m("txt", "text"), m("img", "media")])).toEqual({
      media: ["img"],
      sections: [{ kind: "member", id: "txt", role: "text" }],
      arrangements: ["stack", "media-left", "media-right", "overlay"],
    });
  });

  it("fixed role order whatever the reading order: strip, pair, text, table, other", () => {
    const plan = planStory([
      m("x", "other"),
      m("t2", "table"),
      m("note", "text"),
      m("t1", "table"),
      m("c", "chart"),
      m("k", "metric"),
      m("img", "media"),
    ]);
    expect(plan.media).toEqual(["img"]);
    expect(plan.sections).toEqual([
      { kind: "metrics", ids: ["k"] },
      { kind: "pair", chart: "c", table: "t2" },
      { kind: "member", id: "note", role: "text" },
      { kind: "member", id: "t1", role: "table" },
      { kind: "member", id: "x", role: "other" },
    ]);
  });

  it("HEL-2028: supporting members form one row between the body and the detail, in config order; no pairing", () => {
    const members = [
      m("detail", "table"),
      m("supA", "text"),
      m("supB", "chart"),
      m("head", "metric"),
      m("hero", "chart"),
    ];
    expect(
      planStory(members, { supporting: new Set(["supA", "supB"]), pairs: false }).sections,
    ).toEqual([
      { kind: "metrics", ids: ["head"] },
      { kind: "member", id: "hero", role: "chart" },
      { kind: "supporting", ids: ["supA", "supB"] },
      { kind: "member", id: "detail", role: "table" },
    ]);
  });

  it("HEL-2028: a supporting image is a supporting member, not the media slot", () => {
    const plan = planStory([m("img", "media"), m("note", "text")], {
      supporting: new Set(["img"]),
    });
    expect(plan.media).toEqual([]);
    expect(plan.sections).toEqual([
      { kind: "member", id: "note", role: "text" },
      { kind: "supporting", ids: ["img"] },
    ]);
  });

  it("no metrics means no strip section; a chart alone is not a pair", () => {
    const plan = planStory([m("c", "chart"), m("note", "text")]);
    expect(plan.sections.some((s) => s.kind === "metrics" || s.kind === "pair")).toBe(false);
  });
});

describe("arrangements", () => {
  it("offers the media presets only when there is an image", () => {
    expect(applicableStoryArrangements(false)).toEqual(["stack"]);
    expect(applicableStoryArrangements(true)).toHaveLength(4);
  });
  it("falls back to stack when the stored choice does not apply", () => {
    expect(effectiveStoryArrangement("overlay", ["stack"])).toBe("stack");
    expect(effectiveStoryArrangement("media-left", ["stack", "media-left"])).toBe("media-left");
  });
});

describe("autoStoryArrangement (the stored auto arrangement; spec: Stored group default)", () => {
  it("draws the text beside the image from 8 lg-equivalent columns up, under it below", () => {
    expect(autoStoryArrangement(true, 12)).toBe("media-left");
    expect(autoStoryArrangement(true, 8)).toBe("media-left");
    expect(autoStoryArrangement(true, 7)).toBe("stack");
    expect(autoStoryArrangement(true, 4)).toBe("stack");
  });
  it("is a stack when there is no image to put beside", () => {
    expect(autoStoryArrangement(false, 12)).toBe("stack");
  });
});
