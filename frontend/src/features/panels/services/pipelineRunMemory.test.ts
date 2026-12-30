import { isRunKnown, rememberObservedRun, resetRunBaselines } from "./pipelineRunMemory";

// HEL-2276: a page left open for a day must not keep one id per run. The newest few of each outcome are kept, so a run
// a snapshot can still name (the newest succeeded and the newest finished) is never forgotten.

afterEach(resetRunBaselines);

it("keeps only the newest few runs of a pipeline", () => {
  for (let i = 0; i < 100; i++) rememberObservedRun("p", `r${i}`);
  expect(isRunKnown("r99")).toBe(true);
  expect(isRunKnown("r92")).toBe(true);
  expect(isRunKnown("r0")).toBe(false);
});

it("keeps the newest success however many runs fail after it, and each pipeline apart", () => {
  rememberObservedRun("p", "ok");
  rememberObservedRun("q", "other");
  for (let i = 0; i < 100; i++) rememberObservedRun("p", `f${i}`, "failed");
  expect([isRunKnown("ok"), isRunKnown("other"), isRunKnown("f0")]).toEqual([true, true, false]);
});
