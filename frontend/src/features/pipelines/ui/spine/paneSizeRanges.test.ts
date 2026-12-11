import {
  CENTRE_MIN_WIDTH,
  EDITOR_MIN,
  PREVIEW_MIN,
  centreColumnMin,
  clampSize,
  disclosureOutputRange,
  editorRange,
  outputRange,
  spineRange,
} from "./paneSizeRanges";

// HEL-2033 (design.md D2): pure min/max math. A max below its min means a tiny window: the min wins.

describe("clampSize", () => {
  it("clamps into the range", () => {
    expect(clampSize(100, 180, 480)).toBe(180);
    expect(clampSize(500, 180, 480)).toBe(480);
    expect(clampSize(300, 180, 480)).toBe(300);
  });

  it("lets min win when max is below min", () => {
    expect(clampSize(500, 180, 150)).toBe(180);
    expect(clampSize(100, 180, 150)).toBe(180);
  });
});

describe("pane ranges", () => {
  it("keeps the centre column at its minimum when sizing the steps list", () => {
    expect(CENTRE_MIN_WIDTH).toBe(320);
    expect(spineRange(1200, 340)).toEqual({ min: 180, max: 480 });
    expect(spineRange(900, 340)).toEqual({ min: 180, max: 240 });
    expect(spineRange(900, 0)).toEqual({ min: 180, max: 480 });
    expect(spineRange(400, 0)).toEqual({ min: 180, max: 180 });
  });

  it("keeps the centre column at its minimum when sizing the Output", () => {
    expect(outputRange(1600, 240)).toEqual({ min: 280, max: 720 });
    expect(outputRange(976, 273)).toEqual({ min: 280, max: 383 });
    expect(outputRange(700, 300)).toEqual({ min: 280, max: 280 });
  });

  it("sizes the disclosure Output section against the body height", () => {
    // The centre column keeps the editor minimum, the preview minimum, the gap and its padding (273px), plus the body's
    // and the section's top borders (2px): the maximum can never squeeze the preview below its minimum.
    expect(centreColumnMin(12, 32)).toBe(EDITOR_MIN + PREVIEW_MIN + 12 + 32);
    expect(centreColumnMin(12, 32)).toBe(273);
    expect(disclosureOutputRange(664, 273)).toEqual({ min: 120, max: 389 });
    expect(disclosureOutputRange(300, 273)).toEqual({ min: 120, max: 120 });
  });

  it("leaves the preview its minimum when sizing the editor", () => {
    expect(editorRange(600, 150, 12)).toEqual({ min: 96, max: 438 });
    expect(editorRange(200, 150, 12)).toEqual({ min: 96, max: 96 });
  });
});
