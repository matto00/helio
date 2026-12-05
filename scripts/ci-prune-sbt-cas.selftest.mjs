#!/usr/bin/env node
// HEL-1299 selftest for scripts/ci-prune-sbt-cas.sh on a fixture sbt cache. The fixture lives under
// backend/target (gitignored) -- never under ~ and never the real ~/.cache/sbt. Needs bash only.
// PRUNE_SCRIPT overrides the script under test (used to show the test red against a mutated copy).
import { spawnSync } from "node:child_process";
import {
  mkdirSync,
  mkdtempSync,
  writeFileSync,
  existsSync,
  symlinkSync,
  rmSync,
  readdirSync,
  chmodSync,
} from "node:fs";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";

const root = join(dirname(fileURLToPath(import.meta.url)), "..");
const SCRIPT = process.env.PRUNE_SCRIPT ?? join(root, "scripts", "ci-prune-sbt-cas.sh");
let failed = 0;
const check = (name, ok, detail = "") => {
  if (!ok) failed++;
  process.stdout.write(`${ok ? "ok  " : "FAIL"} ${name}${ok ? "" : ` -- ${detail}`}\n`);
};

const hex = (c) => c.repeat(64);
const blob = (c, size) => `sha256-${hex(c)}-${size}`; // CAS filename form
const ref = (c, size) => `sha256-${hex(c)}/${size}`; // form named inside `ac` entries

function build() {
  mkdirSync(join(root, "backend", "target"), { recursive: true });
  const base = mkdtempSync(join(root, "backend", "target", "prune-selftest-"));
  const cache = join(base, "sbt");
  const out = join(base, "out");
  for (const d of ["cas", "ac", "proc"]) mkdirSync(join(cache, "v2", d), { recursive: true });
  mkdirSync(join(out, "jvm"), { recursive: true });
  // CAS: a, b referenced by output links; c, d unreferenced.
  for (const [c, n] of [
    ["a", 3],
    ["b", 4],
    ["c", 5],
    ["d", 6],
  ])
    writeFileSync(join(cache, "v2", "cas", blob(c, n)), "x".repeat(n));
  symlinkSync(join(cache, "v2", "cas", blob("a", 3)), join(out, "jvm", "a.jar"));
  symlinkSync(join(cache, "v2", "cas", blob("b", 4)), join(out, "jvm", "b.zip"));
  const acEntry = (...refs) =>
    JSON.stringify({
      outputFiles: refs.map((r, i) => `\${OUT}/f${i}>${r}`),
      origin: "disk",
      exitCode: 0,
      contents: [],
      isExecutable: [],
    });
  const ac = join(cache, "v2", "ac");
  writeFileSync(join(ac, "keep-both"), acEntry(ref("a", 3), ref("b", 4)));
  writeFileSync(join(ac, "drop-one-pruned"), acEntry(ref("a", 3), ref("c", 5)));
  writeFileSync(join(ac, "drop-all-pruned"), acEntry(ref("d", 6)));
  writeFileSync(
    join(ac, "keep-no-blobs"),
    JSON.stringify({ outputFiles: [], origin: "disk", exitCode: 0 }),
  );
  // A blob whose hex matches a kept one but with a different size must not count as kept.
  writeFileSync(join(ac, "drop-wrong-size"), acEntry(ref("a", 99)));
  writeFileSync(join(cache, "v2", "proc", "p1"), "proc");
  return { base, cache, out };
}
const run = (mode, f, extra = {}) =>
  spawnSync("bash", [SCRIPT, mode], {
    encoding: "utf8",
    env: { ...process.env, SBT_CACHE_DIR: f.cache, OUT_DIR: f.out, ...extra },
  });
const names = (f, d) => readdirSync(join(f.cache, "v2", d)).sort();

const fixtures = [];
try {
  // report mode deletes nothing
  let f = build();
  fixtures.push(f);
  let r = run("report", f);
  check("report exits 0", r.status === 0, r.stderr);
  check("report deletes no CAS blob", names(f, "cas").length === 4);
  check("report deletes no ac entry", names(f, "ac").length === 5);
  check(
    "report prints ac kept/dropped counts",
    /ac:\s+total=5 kept=2 dropped=3/.test(r.stdout),
    r.stdout,
  );

  // prune mode
  f = build();
  fixtures.push(f);
  r = run("prune", f);
  check("prune exits 0", r.status === 0, r.stderr + r.stdout);
  check(
    "referenced CAS blobs kept, unreferenced removed",
    names(f, "cas").join() === [blob("a", 3), blob("b", 4)].join(),
    names(f, "cas").join(),
  );
  check(
    "ac: entries whose every blob survives are kept (sha256-hex/size matched to sha256-hex-size)",
    names(f, "ac").includes("keep-both") && names(f, "ac").includes("keep-no-blobs"),
    names(f, "ac").join(),
  );
  check(
    "ac: entries naming a pruned (or wrong-size) blob are dropped",
    !names(f, "ac").some((n) => n.startsWith("drop-")),
    names(f, "ac").join(),
  );
  check("proc untouched", names(f, "proc").join() === "p1");
  check(
    "output symlinks untouched and resolvable",
    existsSync(join(f.out, "jvm", "a.jar")) && existsSync(join(f.out, "jvm", "b.zip")),
  );
  check(
    "prune log reports ac kept/dropped counts",
    /ac:\s+total=5 kept=2 dropped=3/.test(r.stdout) &&
      /cas:\s+total=4 kept=2 dropped=2/.test(r.stdout),
    r.stdout,
  );

  // a non-CAS symlink that `find` yields last must be skipped, not abort the script (regression: errexit + pipefail)
  f = build();
  fixtures.push(f);
  mkdirSync(join(f.out, "zz"), { recursive: true });
  writeFileSync(join(f.base, "elsewhere.txt"), "not in the CAS");
  symlinkSync(join(f.base, "elsewhere.txt"), join(f.out, "zz", "zz-last.txt"));
  r = run("prune", f);
  check("non-CAS symlink does not abort prune", r.status === 0, `status ${r.status} ${r.stderr}`);
  check(
    "non-CAS symlink: referenced blobs kept, others pruned",
    names(f, "cas").join() === [blob("a", 3), blob("b", 4)].join(),
    names(f, "cas").join(),
  );

  // HEL-1926: a link to a CAS-shaped NAME that lives OUTSIDE v2/cas must not keep the same-named CAS blob. The
  // blob is only referenced by that outside link, so it has to be pruned (a basename-only match would keep it).
  f = build();
  fixtures.push(f);
  writeFileSync(join(f.cache, "v2", "cas", blob("e", 7)), "e".repeat(7));
  mkdirSync(join(f.base, "outside"), { recursive: true });
  writeFileSync(join(f.base, "outside", blob("e", 7)), "not the CAS copy");
  mkdirSync(join(f.out, "yy"), { recursive: true });
  symlinkSync(join(f.base, "outside", blob("e", 7)), join(f.out, "yy", "outside-cas-named"));
  r = run("prune", f);
  check("CAS-named link outside v2/cas: prune exits 0", r.status === 0, r.stderr + r.stdout);
  check(
    "CAS-named link outside v2/cas does not keep the same-named blob",
    names(f, "cas").join() === [blob("a", 3), blob("b", 4)].join(),
    names(f, "cas").join(),
  );

  // HEL-1926 fail-closed: the ONLY link to a CAS blob sits in a directory find cannot read. The prune must abort and
  // delete nothing, never treat the blob as unreferenced. Skipped as root (permissions do not bind it).
  if (process.getuid?.() === 0) {
    process.stdout.write("skip unreadable-OUT_DIR case (running as root)\n");
  } else {
    f = build();
    fixtures.push(f);
    writeFileSync(join(f.cache, "v2", "cas", blob("g", 8)), "g".repeat(8));
    const locked = join(f.out, "locked");
    mkdirSync(locked, { recursive: true });
    symlinkSync(join(f.cache, "v2", "cas", blob("g", 8)), join(locked, "only-link"));
    chmodSync(locked, 0o000);
    try {
      r = run("prune", f);
      check(
        "unreadable OUT_DIR subdirectory: prune exits non-zero",
        r.status !== 0,
        `status ${r.status}`,
      );
      check(
        "unreadable OUT_DIR subdirectory: nothing deleted",
        names(f, "cas").length === 5 && names(f, "ac").length === 5,
        names(f, "cas").join(),
      );
    } finally {
      chmodSync(locked, 0o755);
    }
  }

  // refuses (and deletes nothing) when the output references no blob -- e.g. a failed restore
  f = build();
  fixtures.push(f);
  rmSync(join(f.out, "jvm", "a.jar"));
  rmSync(join(f.out, "jvm", "b.zip"));
  r = run("prune", f);
  check("prune refuses when output references no CAS blob", r.status === 1, `status ${r.status}`);
  check("refusal deletes nothing", names(f, "cas").length === 4 && names(f, "ac").length === 5);

  // refuses without a compile output dir
  r = run("prune", f, { OUT_DIR: join(f.base, "missing") });
  check("prune refuses without a compile output dir", r.status === 1);

  // HEL-1936: under a comma-decimal locale $EPOCHREALTIME reads "<s>,<us>"; the old `${EPOCHREALTIME/./}` kept the
  // comma, bash arithmetic then took the comma-expression's last operand (the microseconds only), and a lap that
  // crossed a whole-second boundary reported a silently wrong phase time (e.g. -796ms, exit 0). A `du` shim forces
  // the size_before lap across a second boundary; the lap must then read 1000-4999 ms (the upper bound
  // also catches a half-fixed script whose first lap, from the lap_prev initialiser, reads ~1.8e12 ms).
  const localedef = spawnSync("sh", ["-c", "command -v localedef"], {
    encoding: "utf8",
  }).stdout.trim();
  const realDu = spawnSync("sh", ["-c", "command -v du"], { encoding: "utf8" }).stdout.trim();
  f = build();
  fixtures.push(f);
  const locDir = join(f.base, "loc");
  mkdirSync(locDir, { recursive: true });
  const built = localedef
    ? spawnSync(localedef, ["-i", "de_DE", "-f", "UTF-8", join(locDir, "de_DE.UTF-8")], {
        encoding: "utf8",
      })
    : null;
  if (!built || built.status !== 0) {
    const piece = localedef ? "the de_DE locale source (localedef failed)" : "localedef";
    process.stdout.write(`SKIP comma-decimal locale lap case: missing ${piece}\n`);
  } else {
    const shim = join(f.base, "shim");
    mkdirSync(shim, { recursive: true });
    writeFileSync(join(shim, "du"), `#!/bin/sh\nsleep 1.2\nexec ${realDu} "$@"\n`);
    chmodSync(join(shim, "du"), 0o755);
    r = run("prune", f, {
      LOCPATH: locDir,
      LC_ALL: "de_DE.UTF-8",
      PATH: `${shim}:${process.env.PATH}`,
    });
    const lap = /size_before=(-?\d+)ms/.exec(r.stdout);
    check("comma-decimal locale: prune exits 0", r.status === 0, r.stderr + r.stdout);
    check(
      "comma-decimal locale: a lap across a second boundary reports 1000-4999 ms",
      lap !== null && Number(lap[1]) >= 1000 && Number(lap[1]) < 5000,
      `size_before lap ${lap ? lap[1] : "missing"} ms`,
    );
  }
} finally {
  for (const f of fixtures) rmSync(f.base, { recursive: true, force: true });
}
if (failed) {
  process.stdout.write(`${failed} check(s) failed\n`);
  process.exit(1);
}
process.stdout.write("all prune-sbt-cas checks passed\n");
