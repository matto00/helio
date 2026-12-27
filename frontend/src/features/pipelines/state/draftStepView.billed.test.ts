// HEL-2288 (design.md D5): the step views of billed nodes: the end of a draft, and the words for each reason.

import type { NodeResult, WalkResult } from "../evaluator";
import { createViewTracker, mapStepView, NO_TRANSPORT, type ViewPage } from "./draftStepView";
import type { NodeSample } from "./nodeSample";

const walkOf = (node: NodeResult): WalkResult =>
  ({ order: ["a"], nodes: new Map([["a", node]]) }) as WalkResult;
const okWalk = (n: number) =>
  walkOf({ status: "ok", count: 1, rows: [{ n }] } as unknown as NodeResult);
const broken = walkOf({ status: "error", message: "bad config" } as NodeResult);

const page = (hasDraft: boolean): ViewPage => ({
  hasDraft,
  billed: new Map(),
  serverPreview: true,
  sourceName: () => "events",
});

it("forgets the draft's rows when the draft ends and the page keeps walking the saved steps", () => {
  const tracker = createViewTracker();
  tracker.derive(okWalk(2), okWalk(1), NO_TRANSPORT, false, page(true));
  const after = tracker.derive(broken, okWalk(1), NO_TRANSPORT, false, page(false));
  expect(after.get("a")?.rows).toEqual([{ n: 1 }]);
});

const sample = (state: NodeSample["state"]): NodeSample => ({
  state,
  reads: { rootSourceIds: ["bq"], joinedSourceIds: [] },
  offer: [],
  canLoad: false,
  billedMissing: true,
  billedJoin: false,
  ai: false,
  tooLargeSourceId: "bq",
});

const viewOf = (state: NodeSample["state"]) =>
  mapStepView({
    stepId: "a",
    node: { status: "error", message: "root 'r1' has no frame" } as NodeResult,
    walk: broken,
    transport: NO_TRANSPORT,
    lastGood: undefined,
    sampleLoading: false,
    billed: sample(state),
    hasDraft: false,
    sourceName: () => "events",
  });

it.each([
  ["waiting", "waiting", undefined],
  ["failed", "waiting", undefined],
  ["loading", "pending", undefined],
  ["noSample", "notPreviewed", "noSample"],
  ["tooLargeJoin", "notPreviewed", "tooLargeJoin"],
] as const)(
  "a billed node that is %s is shown as %s, never as an error",
  (state, status, reason) => {
    const view = viewOf(state);
    expect(view.status).toBe(status);
    expect(view.reason).toBe(reason);
    expect(view.message ?? "").not.toMatch(/AI step|Save & run|draft/);
  },
);

it("says an AI step is shown after a run when there is no draft", () => {
  const view = mapStepView({
    stepId: "a",
    node: { status: "notPreviewed" } as NodeResult,
    walk: broken,
    transport: NO_TRANSPORT,
    lastGood: undefined,
    sampleLoading: false,
    billed: sample("ready"),
    hasDraft: false,
  });
  expect(view.message).toBe("not previewed (AI step): shown after a run");
});
