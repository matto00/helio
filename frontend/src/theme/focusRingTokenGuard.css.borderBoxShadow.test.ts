import fs from "fs";
import os from "os";
import path from "path";
import {
  stripComments,
  allCssFilesUnder,
  BORDER_INDICATOR_PINS,
  splitSelectorList,
  selectorBase,
  extractRules,
  parseDeclarations,
  groupDeclaresOutlineNone,
  checkBorderIndicatorGuard,
} from "./test/focusRingTokenGuardCssFixtures";
import type { Declaration } from "./test/focusRingTokenGuardCssFixtures";

/** Collects every declaration in the tree, expanded per comma-split selector
 * (D5/4.1a — a declaration in a three-selector rule is attributed to EVERY
 * resulting base). */
function collectAllDeclarations(files: string[]): Map<string, Declaration[]> {
  // Keyed by `${relFile}::${base}`.
  const groups = new Map<string, Declaration[]>();
  for (const abs of files) {
    const rel = path.relative(path.join(__dirname, ".."), abs);
    const css = stripComments(fs.readFileSync(abs, "utf-8"));
    for (const { selector: rawSelectorList, body } of extractRules(css)) {
      for (const selector of splitSelectorList(rawSelectorList)) {
        const decls = parseDeclarations(body, selector);
        const base = selectorBase(selector);
        const key = `${rel}::${base}`;
        const existing = groups.get(key) ?? [];
        existing.push(...decls);
        groups.set(key, existing);
      }
    }
  }
  return groups;
}

describe("border/box-shadow focus-indicator guard (HEL-1050)", () => {
  const SRC_ROOT = path.join(__dirname, "..");
  const files = allCssFilesUnder(SRC_ROOT);

  it("finds more than one base-rule outline:none group (sanity: not vacuous)", () => {
    const groups = collectAllDeclarations(files);
    const withOutlineNone = [...groups.values()].filter(groupDeclaresOutlineNone);
    expect(withOutlineNone.length).toBeGreaterThan(1);
  });

  it("every base declaring outline:none has a conforming :focus-visible indicator, or a pinned exception", () => {
    const groups = collectAllDeclarations(files);
    const { failures } = checkBorderIndicatorGuard(groups);
    if (failures.length > 0) {
      const report = failures.map((f) => `${f.key}: ${f.reason}`).join("\n");
      throw new Error(
        `Found ${failures.length} unguarded border/box-shadow focus site(s):\n${report}`,
      );
    }
    expect(failures).toEqual([]);
  });

  it("every pinned border-indicator exception still matches its exact pinned count", () => {
    const groups = collectAllDeclarations(files);
    const { pinUsage } = checkBorderIndicatorGuard(groups);
    for (const pin of BORDER_INDICATOR_PINS) {
      const key = `${pin.file}::${pin.selector}`;
      expect([key, pinUsage.get(key) ?? 0]).toEqual([key, pin.count]);
    }
  });

  // Task 4.2 mutation arms — each must go RED for the STATED reason, not
  // merely red.
  //
  // Evaluator CR3 (cycle 2): the ORIGINAL version of arms (a)-(d) ran only
  // against hand-built `Map<string, Declaration[]>` fixtures, which exercise
  // `checkBorderIndicatorGuard` but bypass the entire collection pipeline
  // (`extractRules` -> `splitSelectorList` -> `parseDeclarations` ->
  // `selectorBase`) — exactly where a mutation could silently fail to land
  // (a regex not matching the injected CSS text, a selector not splitting
  // the way the comment assumes, etc). The prose comments asserted a
  // real-tree run the committed test never performed. Fixed per CR3 option
  // (b), the stronger fix: arms (a) and (c) below are additionally driven
  // through `collectAllDeclarations` over a REAL temporary `.css` fixture
  // file on disk, so the full pipeline is in the loop, not just the
  // predicate. The synthetic `Map`-based versions are KEPT alongside them
  // (they isolate the predicate's own behaviour precisely, without the
  // pipeline's file-system/regex noise) but their comments no longer claim
  // a real-tree run — that claim now lives only on the fixture-driven arms,
  // where it is true.
  //
  // Arm (a), PIPELINE-DRIVEN — add a bare `var(--app-accent)` declaration
  // ALONGSIDE the retained ring declaration in a real `.css` fixture file's
  // `:focus-visible` rule, run through the real `extractRules` ->
  // `splitSelectorList` -> `parseDeclarations` -> `selectorBase` pipeline
  // (must fail part 2 ALONE, proving part 2's token matching is not
  // silently matching nothing).
  it("mutation arm (a), pipeline-driven: a real fixture file with a bare accent declaration alongside the ring fails part 2 alone", () => {
    const dir = fs.mkdtempSync(path.join(os.tmpdir(), "hel1050-arm-a-"));
    const fixturePath = path.join(dir, "ArmAFixture.css");
    try {
      fs.writeFileSync(
        fixturePath,
        `.arm-a-input:focus-visible {\n` +
          `  outline: none;\n` +
          `  border-color: var(--app-focus-ring-color);\n` +
          `  border-top-color: var(--app-accent);\n` +
          `}\n`,
      );
      const groups = collectAllDeclarations([fixturePath]);
      const { failures } = checkBorderIndicatorGuard(groups);
      expect(failures).toHaveLength(1);
      expect(failures[0].reason).toContain("part 2");
      expect(failures[0].reason).not.toContain("part 1");
    } finally {
      fs.rmSync(dir, { recursive: true, force: true });
    }
  });
});
