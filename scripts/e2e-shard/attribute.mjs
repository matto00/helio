// Attributing Playwright report results to the spec file that holds each test now (HEL-1778;
// moved verbatim from e2e-shard.mjs).
import { filesFromList, median } from "./partition.mjs";

function sumDurations(node, acc) {
  for (const spec of node.specs ?? []) {
    for (const t of spec.tests ?? []) {
      for (const r of t.results ?? []) acc.ms += r.duration ?? 0;
    }
  }
  for (const c of node.suites ?? []) sumDurations(c, acc);
}

/** Every test of a Playwright JSON document (report or list) as {file, titlePath, ms}; titlePath = describe chain + title. */
export function testsOf(doc) {
  const out = [];
  const walk = (node, file, chain) => {
    for (const spec of node.specs ?? []) {
      let ms = 0;
      for (const t of spec.tests ?? []) for (const r of t.results ?? []) ms += r.duration ?? 0;
      out.push({ file, titlePath: [...chain, spec.title].join(" > "), ms });
    }
    for (const c of node.suites ?? []) walk(c, file, [...chain, c.title]);
  };
  // The top-level suite is the file itself (titled with the file name), so it is not part of the chain.
  for (const top of doc.suites ?? []) walk(top, top.file, []);
  return out;
}

/**
 * HEL-1778: what the CURRENT tree has, from a `playwright test --list --reporter=json` document:
 * which files are discovered and which of them contain each title path (describe chain + title; no file, no project).
 */
export function currentTests(listDoc) {
  const files = new Set(filesFromList(listDoc));
  const byTitle = new Map();
  for (const t of testsOf(listDoc))
    (byTitle.get(t.titlePath) ?? byTitle.set(t.titlePath, new Set()).get(t.titlePath)).add(t.file);
  return { files, byTitle };
}

/** The file a reported result is weighted to (HEL-1778 rules), or null when it is to be dropped. Throws when ambiguous. */
export function attributeFile(reportedFile, titlePath, current) {
  const holders = current.byTitle.get(titlePath);
  if (holders?.has(reportedFile)) return reportedFile;
  if (holders?.size === 1) return [...holders][0];
  if (holders && holders.size > 1)
    throw new Error(
      `ambiguous moved test: ${JSON.stringify(titlePath)} (reported in ${reportedFile}) is now in several files [${[...holders].sort()}]`,
    );
  return current.files.has(reportedFile) ? reportedFile : null;
}

/**
 * Per file, summed ms across ALL shard reports of ONE run. reports = parsed results.json docs.
 * With `current` (from currentTests) each result is attributed by title path; `diag` (optional) collects
 * `{reattributed: [{titlePath, from, to}], dropped: [{titlePath, file}]}`.
 */
export function fileSumsForRun(reports, current, diag) {
  const sums = new Map();
  if (!current) {
    for (const doc of reports) {
      for (const top of doc.suites ?? []) {
        const acc = { ms: 0 };
        sumDurations(top, acc);
        sums.set(top.file, (sums.get(top.file) ?? 0) + acc.ms);
      }
    }
    return sums;
  }
  for (const doc of reports) {
    for (const t of testsOf(doc)) {
      const to = attributeFile(t.file, t.titlePath, current);
      if (to === null) {
        diag?.dropped.push({ titlePath: t.titlePath, file: t.file });
        continue;
      }
      if (to !== t.file) diag?.reattributed.push({ titlePath: t.titlePath, from: t.file, to });
      sums.set(to, (sums.get(to) ?? 0) + t.ms);
    }
  }
  return sums;
}

/** Median across runs (of per-run sums), whole seconds, min 1. Files absent from a run skip it. */
export function weightsFromRuns(runSums) {
  const per = new Map();
  for (const sums of runSums)
    for (const [f, ms] of sums) (per.get(f) ?? per.set(f, []).get(f)).push(ms / 1000);
  return new Map([...per].map(([f, v]) => [f, Math.max(1, Math.round(median(v)))]));
}
