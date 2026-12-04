import fs from "fs";
import os from "os";
import path from "path";
import {
  stripComments,
  INDICATOR_PROPERTIES,
  splitSelectorList,
  selectorBase,
  extractRules,
  parseDeclarations,
  declarationIsBareAccent,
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
  // Arm (c), PIPELINE-DRIVEN — a real fixture file whose ONLY rule declares
  // `outline: none` with no sibling `:focus-visible` rule anywhere in the
  // file, run through the same real pipeline. Must fail the selector-base
  // check (no rule in the file can satisfy part 1).
  it("mutation arm (c), pipeline-driven: a real fixture file with an unguarded outline:none fails part 1", () => {
    const dir = fs.mkdtempSync(path.join(os.tmpdir(), "hel1050-arm-c-"));
    const fixturePath = path.join(dir, "ArmCFixture.css");
    try {
      fs.writeFileSync(fixturePath, `.arm-c-input {\n  outline: none;\n}\n`);
      const groups = collectAllDeclarations([fixturePath]);
      const { failures } = checkBorderIndicatorGuard(groups);
      expect(failures).toHaveLength(1);
      expect(failures[0].reason).toContain("part 1");
    } finally {
      fs.rmSync(dir, { recursive: true, force: true });
    }
  });

  // Arm (a), SYNTHETIC — isolates `checkBorderIndicatorGuard`'s own
  // predicate against a hand-built `Declaration[]` group, bypassing
  // `extractRules`/`splitSelectorList`/`parseDeclarations`/`selectorBase`
  // entirely (those are covered by the pipeline-driven arm above). Kept
  // because it pins the predicate's behaviour precisely, without needing to
  // reason about CSS-text regex matching at the same time.
  it("mutation arm (a), synthetic: a hand-built group with a bare accent declaration alongside the ring fails part 2 alone", () => {
    const groups = new Map<string, Declaration[]>();
    const key = "shared/ui/inputs.css::.ui-input";
    groups.set(key, [
      { property: "outline", value: "none", selector: ".ui-input:focus-visible" },
      {
        property: "border-color",
        value: "var(--app-focus-ring-color)",
        selector: ".ui-input:focus-visible",
      },
      // The injected mutation: a bare accent reference ALONGSIDE the ring.
      {
        property: "border-top-color",
        value: "var(--app-accent)",
        selector: ".ui-input:focus-visible",
      },
    ]);
    const { failures } = checkBorderIndicatorGuard(groups);
    expect(failures).toHaveLength(1);
    expect(failures[0].reason).toContain("part 2");
    expect(failures[0].reason).not.toContain("part 1");
  });

  // Arm (b), SYNTHETIC — delete the ring-token declaration from the
  // focus-visible rule, leaving only the (differently-named)
  // `--app-accent-dim` halo. This is the vacuity check: without part 1, ANY
  // box-shadow at all would satisfy the guard. Must fail part 1. Isolates
  // the predicate only (see the arm (a)/(c) comment above for why the
  // pipeline is exercised separately, and CONTRIBUTING.md's file-size
  // guidance is why not every arm gets a fixture-file twin here).
  it("mutation arm (b), synthetic: a hand-built group with the ring declaration deleted fails part 1 (vacuity)", () => {
    const groups = new Map<string, Declaration[]>();
    const key = "shared/ui/inputs.css::.ui-input";
    groups.set(key, [
      { property: "outline", value: "none", selector: ".ui-input:focus-visible" },
      // Ring declaration deleted — only the halo remains.
      {
        property: "box-shadow",
        value: "0 0 0 3px var(--app-accent-dim)",
        selector: ".ui-input:focus-visible",
      },
    ]);
    const { failures } = checkBorderIndicatorGuard(groups);
    expect(failures).toHaveLength(1);
    expect(failures[0].reason).toContain("part 1");
    expect(failures[0].reason).not.toContain("part 2");
  });

  // Arm (c), SYNTHETIC — a hand-built base rule declares `outline: none`
  // with no sibling `:focus-visible` rule at all. Must fail the
  // selector-base check (no rule anywhere in the group can satisfy part 1).
  // See the pipeline-driven arm (c) above for the same case run through the
  // real file-collection pipeline.
  it("mutation arm (c), synthetic: a hand-built group with an unguarded outline:none fails part 1", () => {
    const groups = new Map<string, Declaration[]>();
    const key = "some/File.css::.some-input";
    groups.set(key, [{ property: "outline", value: "none", selector: ".some-input" }]);
    const { failures } = checkBorderIndicatorGuard(groups);
    expect(failures).toHaveLength(1);
    expect(failures[0].reason).toContain("part 1");
  });

  // Arm (d), SYNTHETIC — a GREEN assertion, not a red one. With task 3.5
  // correctly applied, the guard must be green while PanelGrid.css's
  // untouched hover rule
  // `.ui-input.panel-grid-card__title-input:hover:not(:disabled):not(:focus)`
  // (declaring `border-bottom-color: var(--app-accent)`) is present in the
  // SAME group as the fixed base + :focus-visible rules. The group here is
  // hand-built (mirroring the REAL `PanelGrid.css` shape, verified against
  // the live guard run over the real tree via the "every base declaring
  // outline:none…" test above, which passes against this exact file). The
  // inline `isFocusRuleNaiveSubstring` swap below, run against this same
  // hand-built group, is what actually demonstrates the `:not(...)`
  // handling is load-bearing — it turns RED under the naive substring
  // implementation, so this arm is not vacuous.
  it("mutation arm (d), synthetic: a hand-built group mirroring PanelGrid.css's shape stays green with the untouched hover rule present", () => {
    const groups = new Map<string, Declaration[]>();
    const key = "features/panels/ui/grid/PanelGrid.css::.ui-input.panel-grid-card__title-input";
    groups.set(key, [
      { property: "border", value: "none", selector: ".ui-input.panel-grid-card__title-input" },
      {
        property: "border-bottom",
        value: "1px solid var(--app-accent)",
        selector: ".ui-input.panel-grid-card__title-input",
      },
      // The untouched hover rule this ticket deliberately does not edit.
      {
        property: "border-color",
        value: "transparent",
        selector: ".ui-input.panel-grid-card__title-input:hover:not(:disabled):not(:focus)",
      },
      {
        property: "border-bottom-color",
        value: "var(--app-accent)",
        selector: ".ui-input.panel-grid-card__title-input:hover:not(:disabled):not(:focus)",
      },
      {
        property: "outline",
        value: "none",
        selector: ".ui-input.panel-grid-card__title-input:focus-visible",
      },
      {
        property: "box-shadow",
        value: "none",
        selector: ".ui-input.panel-grid-card__title-input:focus-visible",
      },
      {
        property: "border-bottom-color",
        value: "var(--app-focus-ring-color)",
        selector: ".ui-input.panel-grid-card__title-input:focus-visible",
      },
    ]);
    const { failures } = checkBorderIndicatorGuard(groups);
    expect(failures).toEqual([]);

    // Confirm this arm is not vacuous: swap in a naive substring
    // implementation of isFocusRule (`selector.includes(":focus")`, which
    // admits the hover rule's `:not(:focus)` and turns part 2 red on the
    // untouched hover declaration) and verify it DOES flip red.
    function isFocusRuleNaiveSubstring(selector: string): boolean {
      return selector.includes(":focus");
    }
    function checkWithNaiveIsFocusRule(decls: Declaration[]): boolean {
      const part2Violations = decls.filter(
        (d) =>
          INDICATOR_PROPERTIES.has(d.property) &&
          isFocusRuleNaiveSubstring(d.selector) &&
          declarationIsBareAccent(d.value),
      );
      return part2Violations.length === 0;
    }
    const groupDecls = groups.get(key)!;
    expect(checkWithNaiveIsFocusRule(groupDecls)).toBe(false);
  });
});
