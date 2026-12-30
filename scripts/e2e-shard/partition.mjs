// Weight table parsing, LPT partition and selection checks (moved verbatim from e2e-shard.mjs).

export function median(nums) {
  if (nums.length === 0) return 0;
  const s = [...nums].sort((a, b) => a - b);
  const mid = s.length >> 1;
  return s.length % 2 ? s[mid] : (s[mid - 1] + s[mid]) / 2;
}

/** Nearest-rank 75th percentile (index ceil(0.75 x n) - 1); 0 for no values. Mirrors TestShards.defaultWeight. */
export function percentile75(nums) {
  if (nums.length === 0) return 0;
  const s = [...nums].sort((a, b) => a - b);
  return s[Math.ceil(0.75 * s.length) - 1];
}

/** Parse `<file>\t<seconds>` rows; `#` comments and blanks ignored. */
export function parseWeights(text) {
  const out = new Map();
  for (const raw of text.split("\n")) {
    const line = raw.trim();
    if (!line || line.startsWith("#")) continue;
    const [file, sec] = line.split("\t");
    const n = Number(sec);
    if (!file || !Number.isFinite(n) || n < 0)
      throw new Error(`bad weight row: ${JSON.stringify(raw)}`);
    out.set(file, n);
  }
  return out;
}

/**
 * Weight per discovered file; unknown = 75th percentile of the table rows for DISCOVERED files. Set above the median so
 * that a new spec is more likely to leave its leg slack than to overload it.
 */
export function resolveWeights(files, table) {
  const known = files.filter((f) => table.has(f)).map((f) => table.get(f));
  const fallback = percentile75(known);
  const weights = new Map();
  const defaulted = [];
  for (const f of files) {
    if (table.has(f)) weights.set(f, table.get(f));
    else {
      weights.set(f, fallback);
      defaulted.push(f);
    }
  }
  const stale = [...table.keys()].filter((f) => !files.includes(f)).sort();
  return { weights, defaulted: defaulted.sort(), stale };
}

/** HEL-2334: the files a run shards. `part` is the chosen list, or null for the whole suite. */
export function choosePart(discovered, part) {
  if (part === null) return { files: discovered, undiscovered: [] };
  const files = discovered.filter((f) => part.includes(f));
  const undiscovered = part.filter((f) => !discovered.includes(f));
  if (files.length === 0)
    throw new Error(`no file of the part is a test Playwright discovers: ${part.join(", ")}`);
  return { files, undiscovered };
}

/** The part from `E2E_PART_FILES` (a JSON list), or null. The `e2e-part` job must have one. */
export function partFromEnv(env) {
  const raw = env.E2E_PART_FILES ?? "";
  if (raw === "" && env.GITHUB_JOB !== "e2e-part") return null;
  let list;
  try {
    list = JSON.parse(raw);
  } catch {
    list = undefined;
  }
  if (!Array.isArray(list) || list.length === 0)
    throw new Error(`E2E_PART_FILES is not a list of spec files: "${raw}"`);
  return list;
}

/** LPT: sort by (-weight, path), give each to the least-loaded leg (ties: lowest index). */
export function partition(files, weights, count) {
  const legs = Array.from({ length: count }, () => ({ files: [], load: 0 }));
  const order = [...files].sort(
    (a, b) => weights.get(b) - weights.get(a) || (a < b ? -1 : a > b ? 1 : 0),
  );
  for (const f of order) {
    let best = 0;
    for (let i = 1; i < count; i++) if (legs[i].load < legs[best].load) best = i;
    legs[best].files.push(f);
    legs[best].load += weights.get(f);
  }
  for (const l of legs) l.files.sort();
  return legs;
}

/** Throws naming every file that is missing, duplicated, or not discovered. */
export function verifyExactlyOnce(files, legs) {
  const seen = new Map();
  for (const l of legs) for (const f of l.files) seen.set(f, (seen.get(f) ?? 0) + 1);
  const disc = new Set(files);
  const missing = files.filter((f) => !seen.has(f));
  const dup = [...seen].filter(([, n]) => n > 1).map(([f]) => f);
  const extra = [...seen.keys()].filter((f) => !disc.has(f));
  if (missing.length || dup.length || extra.length) {
    throw new Error(
      `e2e shard partition is not exact: unassigned=[${missing}] duplicated=[${dup}] not-discovered=[${extra}]`,
    );
  }
}

export function escapeRegExp(s) {
  return s.replace(/[.*+?^${}()|[\]\\/-]/g, "\\$&");
}

/** Anchored CLI arg for a testDir-relative spec file, in Playwright's `/re/` form (no `g`). */
export function fileArg(file) {
  return `/(^|\\/)e2e\\/${escapeRegExp(file)}$/`;
}

/** Throws naming the difference when the listed selection is not exactly the assignment. */
export function verifySelection(assigned, listed) {
  const a = new Set(assigned);
  const l = new Set(listed);
  const unexpected = [...l].filter((f) => !a.has(f)).sort();
  const absent = [...a].filter((f) => !l.has(f)).sort();
  if (unexpected.length || absent.length) {
    throw new Error(
      `e2e selection differs from assignment: would-run-but-unassigned=[${unexpected}] assigned-but-not-selected=[${absent}]`,
    );
  }
}

/** Distinct top-level spec files from a `playwright test --list --reporter=json` document. */
export function filesFromList(doc) {
  if (doc.errors?.length)
    throw new Error(`playwright --list reported errors: ${JSON.stringify(doc.errors)}`);
  return [...new Set((doc.suites ?? []).map((s) => s.file))].sort();
}

/** Exit code for a spawned child: signal-killed (null) maps to non-zero. */
export function exitCodeOf(code, signal) {
  if (code === null || code === undefined) return signal ? 128 : 1;
  return code;
}
