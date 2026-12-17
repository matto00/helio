import { undoRefusalText } from "./undoRefusalText";

const FALLBACK =
  "Nothing was undone: something this change touched has been edited or removed since.";

describe("undoRefusalText", () => {
  it("keeps a named blocker and drops the edit number, the internal kind and the op", () => {
    expect(
      undoRefusalText(
        409,
        'edit 0 (output create): 2 panel(s) were added to the Output "Sales" on dashboard "Q3"; remove or rebind them before undoing',
      ),
    ).toBe(
      'Nothing was undone: 2 panel(s) were added to the Output "Sales" on dashboard "Q3"; remove or rebind them before undoing.',
    );
  });

  it("keeps the whole of a message with several reasons, stripping each prefix", () => {
    expect(
      undoRefusalText(
        409,
        'edit 0 (pipeline create): the Output "A" was added; edit 1: the step "B" was added',
      ),
    ).toBe('Nothing was undone: The Output "A" was added; the step "B" was added.');
  });

  it("falls back for the catch-all and for reasons that carry an id or an internal word", () => {
    for (const message of [
      "edit 0: no undo path for target.kind 'output' op 'update'",
      "edit 0 (panel update): panel 3f2b8c1e-1111-4222-8333-444455556666 was changed since the apply",
      "edit 0 (output update): output 3f2b8c1e-1111-4222-8333-444455556666 was changed since the apply",
      "edit 0 (output delete): structurally unrecoverable — no restoring create API exists for this resource kind",
      "edit 0 (panel update): journal is missing its captured resulting state",
      "edit 0 (pipelineStep update): the dataSource was renamed",
    ]) {
      expect(undoRefusalText(409, message)).toBe(FALLBACK);
    }
  });

  it("falls back for the whole message when one reason is detailed and another carries an id", () => {
    expect(
      undoRefusalText(
        409,
        'edit 0 (panel create): 1 panel(s) were added to "Q3"; edit 1 (output update): output 3f2b8c1e-1111-4222-8333-444455556666 was changed',
      ),
    ).toBe(FALLBACK);
  });

  it("ignores internal-looking words inside a quoted, user-chosen name", () => {
    expect(
      undoRefusalText(409, 'edit 0 (output create): the Output "dataSource journal" has panels'),
    ).toBe('Nothing was undone: The Output "dataSource journal" has panels.');
  });

  it("uses plain sentences for a missing application and for anything else", () => {
    expect(undoRefusalText(404, "Patch-set application not found")).toBe(
      "Nothing was undone: this change is no longer available to undo.",
    );
    expect(undoRefusalText(undefined, "boom")).toBe("Couldn't undo this change. Try again.");
    expect(undoRefusalText(500, "Internal error")).toBe("Couldn't undo this change. Try again.");
  });
});
