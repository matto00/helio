// What a run must do (D4): from the event, the branch name and the changed files to the outputs of the `select` job,
// and which job each output switches on. Node built-ins only.
import { checkRows, labelAreas, planPart } from "./areas.mjs";
import { classifyBranch, fullTestReason } from "./branch.mjs";
import { isDocumentation, suitesFor } from "./paths.mjs";

export const FLAGS = [
  "hygiene",
  "docs",
  "frontend",
  "backend",
  "browser",
  "prod_build",
  "part",
  "sweep",
];

/** The ci.yml job each output switches on. */
export const JOB_FLAG = {
  hygiene: "hygiene",
  "docs-checks": "docs",
  frontend: "frontend",
  "frontend-jest": "frontend",
  "backend-compile": "backend",
  backend: "backend",
  "docker-image": "backend",
  e2e: "browser",
  "e2e-prod-build": "prod_build",
  "e2e-part": "part",
  "e2e-sweep": "sweep",
};

/** Jobs a push to main leaves out when it reuses a pull request's result. */
export const REUSABLE_JOBS = ["frontend", "frontend-jest", "backend", "docker-image"];

const no = { docs: false, browser: false, sweep: false };
const full = { hygiene: true, docs: false, frontend: true, backend: true, part: false };
// The values a kind fixes. An output a kind does not name may be true or false.
export const FIXED = {
  docs: {
    hygiene: false,
    docs: true,
    frontend: false,
    backend: false,
    browser: false,
    prod_build: false,
    part: false,
    sweep: false,
  },
  frontend: { ...no, hygiene: true, frontend: true },
  backend: { ...no, hygiene: true, backend: true },
  both: { ...no, hygiene: true, frontend: true, backend: true },
  "full-test": { ...full, browser: true, prod_build: true, sweep: false },
  rc: { ...full, browser: true, prod_build: true, sweep: true },
  main: { ...full, ...no, prod_build: false },
};

/** The outputs that follow from the kind and the changed files alone (everything but the browser parts). */
export function suiteFlags(kind, changed) {
  const added = new Set(changed.flatMap(suitesFor));
  const flags = { ...Object.fromEntries(FLAGS.map((f) => [f, false])), ...FIXED[kind] };
  if (kind === "frontend" || kind === "backend") {
    flags.frontend ||= added.has("frontend");
    flags.backend ||= added.has("backend");
  }
  return flags;
}

const outputs = (kind, flags, part) => ({
  kind,
  ...Object.fromEntries(FLAGS.map((f) => [f, String(flags[f])])),
  part_shards: part ? JSON.stringify(Array.from({ length: part.groups }, (_, i) => i + 1)) : "",
  part_files: part ? JSON.stringify(part.files) : "",
});

function checkDocs(changed, labels) {
  const other = changed.filter((path) => !isDocumentation(path));
  if (other.length > 0)
    throw new Error(
      `a docs/ branch changes documentation only; these files are not: ${other.join(", ")}`,
    );
  if (labels.some((l) => l.startsWith("browser:")))
    throw new Error("a docs/ branch runs no browser test: remove the browser: label");
}

function checkRc(version, changed, tree) {
  const notes = `docs/releases/v${version}.md`;
  if (!changed.includes(notes) || !tree.exists(notes))
    throw new Error(`an rc/${version}/ pull request must commit its release notes, ${notes}`);
}

/** The outputs of one run. Anything that would mean doing less by mistake throws. */
export function select({ event, branch, changed, labels = [], body, tree, areas, weights }) {
  if (event === "push") return outputs("main", suiteFlags("main", []));
  if (event !== "pull_request") throw new Error(`unknown event ${event}`);
  const { kind, version } = classifyBranch(branch);
  if (!Array.isArray(changed) || changed.length === 0)
    throw new Error("the list of changed files is empty or unreadable");
  const flags = suiteFlags(kind, changed);
  if (kind === "docs") {
    checkDocs(changed, labels);
    return outputs(kind, flags);
  }
  if (kind === "full-test" && fullTestReason(body) === null)
    throw new Error(
      "a full-test pull request says why: add a line `Full-test reason: <which fault only the browser tests can catch>` " +
        "to its description, then re-run all jobs",
    );
  if (kind === "rc") checkRc(version, changed, tree);
  if (kind === "full-test" || kind === "rc") {
    checkRows(changed, tree, areas);
    labelAreas(labels, areas);
    return outputs(kind, flags);
  }
  const part = planPart({ changed, labels, tree, areas, weights });
  flags.part = part.files.length > 0;
  flags.prod_build = part.prodBuild;
  return outputs(kind, flags, flags.part ? part : undefined);
}
