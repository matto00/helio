import { sections, sectionLabel } from "./sections";

// HEL-2043 D10: `/proposals/review` is the DEV-only demo-fixture screen (hel1584's motion spec); production reviews live
// in the conversation. Jest pins IS_DEV to false (test/envMock.ts), so this is the production table: no entry, and the
// path falls back to the default label like any unknown route. `/patch-sets/review` stays (RefinementDialog uses it).

describe("sections: /proposals/review is DEV-only", () => {
  it("has no entry in a production build", () => {
    expect(sections.some((s) => s.path === "/proposals/review")).toBe(false);
    expect(sectionLabel("/proposals/review")).not.toBe("Review Proposal");
  });

  it("keeps the patch-set, pipeline and combined review entries", () => {
    for (const path of [
      "/patch-sets/review",
      "/pipeline-proposals/review",
      "/combined-proposals/review",
    ]) {
      expect(sections.some((s) => s.path === path)).toBe(true);
    }
  });
});
