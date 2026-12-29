// More rules, same shape as mutations.mjs: [rule, file, text in it, what replaces it, a case that must go red].
const F = "scripts/nightly/flaky.mjs";
const L = "scripts/nightly/linear.mjs";
const Q = "scripts/release/require-nightly.mjs";
const T = "scripts/nightly/tickets.mjs";
const X = "scripts/nightly/text.mjs";
const RECORDED = "tickets: a run already recorded";

export const MORE_MUTATIONS = [
  [
    "the gather job outlives its budgets",
    "scripts/nightly/gather.mjs",
    `flaky: 600000`,
    `flaky: 1200000`,
    "structure: gather's job limit",
  ],
  [
    "the gather job limit",
    ".github/workflows/e2e-slow.yml",
    `timeout-minutes: 20`,
    `timeout-minutes: 12`,
    "structure: gather's job limit",
  ],
  ["the refusal says how long", Q, `about 20 minutes`, `about 30 minutes`, "release: red refuses"],
  ["a filed run is not filed again", T, `if (same) return`, `if (same && !same) return`, RECORDED],
  [
    "the date alone records nothing",
    T,
    `linear.holding(red.runUrl)).find(recorded)`,
    `linear.holding(nightMark(red.night))).find(() => true)`,
    "tickets: a closed ticket of the same date",
  ],
  ["the run number is exact", X, `(?![0-9])`, ``, "tickets: the link of a longer run number"],
  [
    "only the Run line records a run",
    X,
    "`^Run: [<\\\\[]?",
    "`",
    "tickets: a run link in a repair ticket",
  ],
  ["a rewritten link still counts", X, "[<\\\\[]?$", "$", RECORDED],
  [
    "one comment a date",
    T,
    `if (commented) return`,
    `if (commented && !commented) return`,
    "tickets: an open ticket gets at most one comment",
  ],
  [
    "creation is not the day's comment",
    T,
    `t.id === ticket.id && t.comments.nodes.length > 0`,
    `t.id === ticket.id`,
    "tickets: an open ticket created on the same date",
  ],
  ["a deleted ticket is not open", T, `!t.archivedAt && `, ``, "tickets: a deleted repair ticket"],
  [
    "the create lookup checks the run",
    L,
    `isFresh(t, input) && matches(t)`,
    `isFresh(t, input)`,
    "linear: the lost-answer lookup of a create",
  ],
  [
    "the comment lookup checks the run",
    L,
    `t.id === issueId && matches(t)`,
    `t.id === issueId`,
    "linear: the lost-answer lookup of a comment",
  ],
  [
    "the workflow is looked up from the root",
    Q,
    `"ls-tree", "--full-tree", sha`,
    `"ls-tree", sha`,
    "release: started in a subfolder",
  ],
  [
    "text after the job's name still counts",
    Q,
    "${RESULT_JOB}:(\\\\s|$)",
    "${RESULT_JOB}:\\\\s*$",
    "release: a comment after the job's name",
  ],
  [
    "the pattern finds the real job line",
    Q,
    "`^  ${RESULT_JOB}:",
    "`^ ${RESULT_JOB}:",
    "release: the real workflow file",
  ],
  [
    "each run once",
    F,
    `[...new Map(all.map((r) => [r.id, r])).values()]`,
    `all`,
    "flaky: a run listed twice",
  ],
  [
    "a skipped run fails",
    F,
    `if (once.length < total)`,
    `if (once.length < 0)`,
    "flaky: a run skipped",
  ],
  [
    "a cut-off reply is not a refusal",
    L,
    `if (res.ok && !body)`,
    `if (res.ok && body === 0)`,
    "linear: a cut-off reply",
  ],
  [
    "a cut-off create is looked up",
    L,
    `return { retry: true, message: "Linear could not be reached (the reply was cut off)" };`,
    `return { retry: false, message: "Linear could not be reached (the reply was cut off)" };`,
    "linear: a create whose reply was cut off",
  ],
];
