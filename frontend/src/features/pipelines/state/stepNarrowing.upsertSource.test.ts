// stepNarrowing.test.ts — HEL-384: union's picker inclusion, default config
// seed, and unionConfigOf narrowing helper. No pre-existing stepNarrowing
// test file covered join's narrowing to extend (per task 6.6's fallback: none
// exists for any op today), so this file focuses on the union additions.
// HEL-386 extends this file with the equivalent lookup coverage (task 6.6).

import {
  OP_TYPES,
  STEP_ICONS,
  analyzeWithAiConfigOf,
  convertFormatConfigOf,
  defaultConfigFor,
  generateTextConfigOf,
  isCompleteAiStepConfig,
  requiresCompleteConfigForCreate,
} from "./stepNarrowing";
import type {
  AnalyzeWithAiConfig,
  ConvertFormatConfig,
  GenerateTextConfig,
} from "../types/pipelineStep";
import type { Step } from "../types/step";

function makeStepOfKind<T>(kind: string, config: T): Step {
  const opType = OP_TYPES.find((op) => op.id === kind);
  if (!opType) throw new Error(`${kind} missing from OP_TYPES`);
  return { id: "step-1", opType, label: opType.label, config: config as never, enabled: true };
}

describe("stepNarrowing — HEL-1109 convertformat/analyzewithai/generatetext", () => {
  // design.md D3's central trap: the seed must OMIT from/to, not seed them ""
  // like every sibling string field -- a present-and-empty pair is a 422.
  it("defaultConfigFor('convertformat') omits from/to entirely, not merely leaves them empty", () => {
    const seed = defaultConfigFor("convertformat") as ConvertFormatConfig;
    expect(seed).toEqual({ field: "" });
    expect("from" in seed).toBe(false);
    expect("to" in seed).toBe(false);
  });

  it("defaultConfigFor seeds analyzewithai/generatetext with the shapes their cards edit locally", () => {
    expect(defaultConfigFor("analyzewithai")).toEqual({
      inputField: "",
      instruction: "",
      outputSchema: [],
    });
    expect(defaultConfigFor("generatetext")).toEqual({
      inputField: "",
      instruction: "",
      outputField: "",
    });
  });

  it("convertFormatConfigOf narrows a persisted config, including an unsupported legacy pair", () => {
    const step = makeStepOfKind<ConvertFormatConfig>("convertformat", {
      field: "body",
      from: "csv",
      to: "csv",
      outputField: "converted",
    });
    expect(convertFormatConfigOf(step)).toEqual({
      field: "body",
      from: "csv",
      to: "csv",
      outputField: "converted",
    });
  });

  it("convertFormatConfigOf covers an absent config gracefully for a non-convertformat step", () => {
    const step = makeStepOfKind("select", { fields: [] });
    expect(convertFormatConfigOf(step)).toEqual({ field: "" });
  });

  it("analyzeWithAiConfigOf narrows a persisted config, preserving outputSchema order", () => {
    const step = makeStepOfKind<AnalyzeWithAiConfig>("analyzewithai", {
      inputField: "text",
      instruction: "Extract sentiment",
      outputSchema: [
        { name: "sentiment", type: "string" },
        { name: "confidence", type: "float" },
      ],
    });
    expect(analyzeWithAiConfigOf(step)).toEqual({
      inputField: "text",
      instruction: "Extract sentiment",
      outputSchema: [
        { name: "sentiment", type: "string" },
        { name: "confidence", type: "float" },
      ],
    });
  });

  it("analyzeWithAiConfigOf covers a partial persisted config", () => {
    const step = makeStepOfKind<Partial<AnalyzeWithAiConfig>>("analyzewithai", {
      inputField: "text",
    });
    expect(analyzeWithAiConfigOf(step)).toEqual({
      inputField: "text",
      instruction: "",
      outputSchema: [],
    });
  });

  it("generateTextConfigOf narrows a persisted config", () => {
    const step = makeStepOfKind<GenerateTextConfig>("generatetext", {
      inputField: "notes",
      instruction: "Summarize",
      outputField: "summary",
    });
    expect(generateTextConfigOf(step)).toEqual({
      inputField: "notes",
      instruction: "Summarize",
      outputField: "summary",
    });
  });

  it("generateTextConfigOf covers an absent config", () => {
    const step = makeStepOfKind("select", { fields: [] });
    expect(generateTextConfigOf(step)).toEqual({
      inputField: "",
      instruction: "",
      outputField: "",
    });
  });

  // design.md D3 — [C2]: mutating the SOURCE OF TRUTH (the set of kinds this
  // predicate consults), not a hardcoded twin, proves the guard fails in the
  // direction of its stated purpose.
  describe("requiresCompleteConfigForCreate", () => {
    it("is true for exactly analyzewithai and generatetext", () => {
      const deferred = OP_TYPES.filter((op) => requiresCompleteConfigForCreate(op.id)).map(
        (op) => op.id,
      );
      expect(deferred.sort()).toEqual(["analyzewithai", "generatetext"]);
    });

    it("is false for convertformat and every other existing op", () => {
      expect(requiresCompleteConfigForCreate("convertformat")).toBe(false);
      expect(requiresCompleteConfigForCreate("select")).toBe(false);
      expect(requiresCompleteConfigForCreate("upsertsource")).toBe(false);
    });
  });

  describe("isCompleteAiStepConfig", () => {
    it("rejects an empty analyzewithai draft (the exact seed defaultConfigFor produces)", () => {
      expect(isCompleteAiStepConfig("analyzewithai", defaultConfigFor("analyzewithai"))).toBe(
        false,
      );
    });

    it("accepts a fully-specified analyzewithai config", () => {
      const cfg: AnalyzeWithAiConfig = {
        inputField: "text",
        instruction: "Extract sentiment",
        outputSchema: [{ name: "sentiment", type: "string" }],
      };
      expect(isCompleteAiStepConfig("analyzewithai", cfg)).toBe(true);
    });

    it("rejects an analyzewithai config with an empty outputSchema", () => {
      const cfg: AnalyzeWithAiConfig = {
        inputField: "text",
        instruction: "Extract sentiment",
        outputSchema: [],
      };
      expect(isCompleteAiStepConfig("analyzewithai", cfg)).toBe(false);
    });

    it("rejects an analyzewithai config with a duplicate declared name", () => {
      const cfg: AnalyzeWithAiConfig = {
        inputField: "text",
        instruction: "x",
        outputSchema: [
          { name: "a", type: "string" },
          { name: "a", type: "integer" },
        ],
      };
      expect(isCompleteAiStepConfig("analyzewithai", cfg)).toBe(false);
    });

    it("rejects an analyzewithai config whose declared name collides with inputField", () => {
      const cfg: AnalyzeWithAiConfig = {
        inputField: "text",
        instruction: "x",
        outputSchema: [{ name: "text", type: "string" }],
      };
      expect(isCompleteAiStepConfig("analyzewithai", cfg)).toBe(false);
    });

    it("rejects an empty generatetext draft", () => {
      expect(isCompleteAiStepConfig("generatetext", defaultConfigFor("generatetext"))).toBe(false);
    });

    it("accepts a fully-specified generatetext config", () => {
      const cfg: GenerateTextConfig = {
        inputField: "notes",
        instruction: "Summarize",
        outputField: "summary",
      };
      expect(isCompleteAiStepConfig("generatetext", cfg)).toBe(true);
    });

    it("rejects a generatetext config with a whitespace-only outputField", () => {
      const cfg: GenerateTextConfig = {
        inputField: "notes",
        instruction: "Summarize",
        outputField: "   ",
      };
      expect(isCompleteAiStepConfig("generatetext", cfg)).toBe(false);
    });

    it("treats every non-AI kind as always complete", () => {
      expect(isCompleteAiStepConfig("convertformat", { field: "" })).toBe(true);
    });
  });
});

describe("stepNarrowing — HEL-1136 drift guard: STEP_ICONS vs. backend registry authorability", () => {
  // Task 4.1 — parses the same Scala source of truth
  // `canonicalFieldTypesDriftGuard.test.ts` uses, from repo root. `join` is
  // the one deliberate OP_TYPES exclusion (stepNarrowing.ts comment above
  // OP_TYPES) -- every other Registry-registered kind must have an OP_TYPES
  // entry, or a persisted/agent-created step of that kind renders as
  // "unsupported" with no way to author it in the UI.
  const path = require("path") as typeof import("path");
  const fs = require("fs") as typeof import("fs");

  function findRepoRoot(startDir: string): string {
    let dir = startDir;
    for (let i = 0; i < 10; i++) {
      if (fs.existsSync(path.join(dir, "backend", "src", "main"))) return dir;
      const parent = path.dirname(dir);
      if (parent === dir) break;
      dir = parent;
    }
    throw new Error("Could not locate repo root (backend/src/main) from " + startDir);
  }

  // `PipelineStep.Registry` maps each `XxxStep.Kind -> XxxStep.companion` --
  // the KEY is a reference, not a string literal, so the real kind string
  // lives in each step's own file (`val Kind: String = "..."`). Resolving it
  // there (rather than assuming `XxxStep` lowercases to its kind) is what
  // makes this guard immune to a step class name that doesn't match its wire
  // kind string.
  function parseRegistryStepNames(source: string): string[] {
    const registryBlockMatch = source.match(/val Registry[\s\S]*?Map\(([\s\S]*?)\n\s*\)/);
    if (!registryBlockMatch) throw new Error("Could not locate PipelineStep.Registry block");
    const block = registryBlockMatch[1];
    const names: string[] = [];
    const re = /(\w+Step)\.Kind\s*->/g;
    let m: RegExpExecArray | null;
    while ((m = re.exec(block)) !== null) {
      names.push(m[1]);
    }
    return names;
  }

  function resolveKindString(repoRoot: string, stepClassName: string): string {
    const stepFile = path.join(
      repoRoot,
      "backend/src/main/scala/com/helio/domain/steps",
      `${stepClassName}.scala`,
    );
    const source = fs.readFileSync(stepFile, "utf8");
    const match = source.match(/val Kind:\s*String\s*=\s*"([a-zA-Z]+)"/);
    if (!match) throw new Error(`Could not find "val Kind" in ${stepFile}`);
    return match[1];
  }

  function parseRegistryKinds(repoRoot: string, source: string): string[] {
    return parseRegistryStepNames(source).map((name) => resolveKindString(repoRoot, name));
  }

  // HEL-1136 task 6.3 (design.md Decision 8) — replaces the old
  // `KNOWN_UNLISTED_KINDS` hardcoded frontend exception list: authorability is
  // now a BACKEND declaration (`override def authorable: Boolean = false` on
  // a companion), parsed here from the real step files rather than
  // re-asserted as a frontend constant, so a future backend-declared
  // unauthorable kind doesn't require touching this test at all.
  function parseUnauthorableKinds(repoRoot: string, registryKinds: string[]): Set<string> {
    const stepsDir = path.join(repoRoot, "backend/src/main/scala/com/helio/domain/steps");
    const unauthorable = new Set<string>();
    for (const file of fs.readdirSync(stepsDir)) {
      if (!file.endsWith("Step.scala")) continue;
      const source = fs.readFileSync(path.join(stepsDir, file), "utf8");
      const kindMatch = source.match(/val Kind:\s*String\s*=\s*"([a-zA-Z]+)"/);
      if (!kindMatch) continue;
      const kind = kindMatch[1];
      if (
        registryKinds.includes(kind) &&
        /override def authorable: Boolean\s*=\s*false/.test(source)
      ) {
        unauthorable.add(kind);
      }
    }
    return unauthorable;
  }

  function iconsCoverAuthorableKinds(
    registryKinds: string[],
    unauthorableKinds: Set<string>,
  ): { missing: string[] } {
    const authorableKinds = registryKinds.filter((k) => !unauthorableKinds.has(k));
    const missing = authorableKinds.filter((k) => !(k in STEP_ICONS));
    return { missing };
  }

  it("STEP_ICONS has an entry for every authorable backend-registered kind", () => {
    const repoRoot = findRepoRoot(__dirname);
    const source = fs.readFileSync(
      path.join(repoRoot, "backend/src/main/scala/com/helio/domain/model/PipelineStep.scala"),
      "utf8",
    );
    const registryKinds = parseRegistryKinds(repoRoot, source);
    expect(registryKinds.length).toBe(27);
    const unauthorableKinds = parseUnauthorableKinds(repoRoot, registryKinds);
    // The one currently-declared unauthorable kind (groupby) — asserted here so a future
    // backend declaration change is visible in this test's failure, not silently absorbed.
    expect(unauthorableKinds).toEqual(new Set(["groupby"]));
    const { missing } = iconsCoverAuthorableKinds(registryKinds, unauthorableKinds);
    expect(missing).toEqual([]);
  });

  // [C2] — proven failable in the direction of its STATED PURPOSE by mutating the parsed source
  // of truth (a fake registry kind list), not a hardcoded twin of STEP_ICONS.
  it("fails when an authorable kind has no STEP_ICONS entry (guard is provably not vacuous)", () => {
    const fakeRegistryKinds = ["select", "rename", "totallyMadeUpOpKind"];
    const { missing } = iconsCoverAuthorableKinds(fakeRegistryKinds, new Set());
    expect(missing).toEqual(["totallyMadeUpOpKind"]);
  });
});
