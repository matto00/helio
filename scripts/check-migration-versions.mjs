#!/usr/bin/env node
// HEL-1996: fails when two versioned Flyway migrations in one tree share a version. Flyway refuses to start on
// such a tree (HEL-1991: two concurrent PRs both took V153), so a duplicate that reaches main stops the backend.
//
// Usage: node check-migration-versions.mjs [--ref <git-ref>] [--root <repo-dir>]
//   default   scans the working tree's migration directory (recursively, like Flyway).
//   --ref     scans a committed tree via `git ls-tree -r` (no checkout). It reads the LOCAL object database, so a
//             caller must fetch the ref first. This is the entry point CON-287's auditor-side guard calls.
//   --root    the repository root (default: the repo this script lives in); for tests and other checkouts.
// Fail closed: an unknown ref / git error, or a listing with no versioned migration at all (wrong ref or root),
// is a failure, never a pass.
//
// Known gap (owner ruling `tree-check-only`, 2026-12-06): a PR's CI sees main as it was when that run was
// triggered, and `ci-complete` is not "up to date"-strict, so a sibling merged afterwards is not seen for human
// merges. The `push: main` run detects it; lane merges will be covered once CON-287 ships (until then the lane-brief `git ls-tree origin/main` step remains).
import { execFileSync } from "node:child_process";
import { readdirSync } from "node:fs";
import { basename, dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

export const MIGRATION_DIR = "backend/src/main/resources/db/migration";
// ALLOWLIST (fail closed). Flyway 10.20.1's CompositeMigrationResolver (lines 69-78) runs the SQL resolver, a script
// resolver (V + .cmd/.bat/.ps1/.py/.sh/.bash or no extension), every plugin resolver (META-INF/services registers the
// baseline resolver: B...sql) and the Java resolver. This check understands exactly two FILE name forms, and any other
// file under the migration directory fails as "unrecognised" (evidence/flyway-name-forms-probe.txt).
// NOT checked: class-based migrations (Java or Scala classes in package `db.migration`, found by Flyway's
// ScanningJavaMigrationResolver at the same `classpath:db/migration` location and in the same V version space; a class
// V1__J next to V1__a.sql is refused by Flyway and passes here). Helio has none today. This is a file check, not a
// complete model of every Flyway resolver.
//   V<version>[__<description>].sql   versioned; one shared version space
//   B<version>[__<description>].sql   baseline; its OWN version space (BaselineResolvedMigration.canCompareWith: B only vs B)
// Repeatable `R__<description>.sql` files are NOT supported: they have no version, but Flyway refuses two of them with
// the same description (case-insensitive suffix, `_` equal to a space, across subdirectories), and comparing
// descriptions is deferred (design.md D2), so every R__ file is refused rather than pass unchecked.
// The `V`/`B` prefix is case-SENSITIVE (StringUtils.startsAndEndsWith uses startsWith) and the `.sql` suffix is
// case-INSENSITIVE (stripSuffix upper-cases both); the regex `i` flag is deliberately not used. Parts of a version are
// separated by `.` or `_`. Undo `U` names are not resolved by Flyway Community but are unrecognised here too.
const versionedRe = (prefix) =>
  new RegExp(`^${prefix}(\\d+(?:[._]\\d+)*)(?:__.*)?\\.[sS][qQ][lL]$`);
const VERSIONED = versionedRe("V");
const BASELINE = versionedRe("B");
const REPEATABLE = /^R__.*\.[sS][qQ][lL]$/; // recognised only to give a precise message; never accepted

function parseWith(re, name) {
  const m = re.exec(name);
  if (!m) return null;
  const parts = m[1].split(/[._]/).map((p) => BigInt(p));
  while (parts.length > 1 && parts[parts.length - 1] === 0n) parts.pop();
  return { key: parts.join("."), first: parts[0] };
}

/** Flyway-equal key of a versioned (`V`) file name (parts as integers, trailing zero parts dropped), or null. */
export function parseVersion(name) {
  return parseWith(VERSIONED, name);
}

/** Same for a baseline (`B`) file name, or null. */
export function parseBaseline(name) {
  return parseWith(BASELINE, name);
}

/** Names that are neither V...sql nor B...sql (repeatable R__ files included: not supported). */
export function findUnrecognised(names) {
  return names.filter((n) => !parseVersion(n) && !parseBaseline(n)).sort();
}

/** Groups of two or more names whose versions Flyway treats as equal; `V` and `B` are separate spaces. */
export function findClashes(names) {
  const groups = new Map();
  for (const name of names) {
    for (const [kind, parse] of [
      ["V", parseVersion],
      ["B", parseBaseline],
    ]) {
      const v = parse(name);
      if (!v) continue;
      const id = `${kind}:${v.key}`;
      groups.set(id, { kind, version: v.key, files: [...(groups.get(id)?.files ?? []), name] });
    }
  }
  return [...groups.values()]
    .filter((g) => g.files.length > 1)
    .map((g) => ({ ...g, files: [...g.files].sort() }));
}

/** `V<n>`: one more than the highest leading version component. */
export function nextFreeVersion(names) {
  let max = 0n;
  for (const name of names) {
    const v = parseVersion(name);
    if (v && v.first > max) max = v.first;
  }
  return `V${max + 1n}`;
}

export function formatFailure(clashes, next, source) {
  const lines = [`Duplicate Flyway migration version(s) in ${source}:`];
  for (const c of clashes) {
    const label = c.kind === "B" ? "baseline version" : "version";
    lines.push(`  ${label} ${c.version} is used by ${c.files.length} files:`);
    for (const f of c.files) lines.push(`    - ${f}`);
  }
  lines.push(`Rename the newer migration(s) to the next free version: ${next}.`);
  return lines.join("\n");
}

export function formatUnrecognised(files, source) {
  const lines = [
    `Unrecognised file(s) in the migration directory of ${source}:`,
    ...files.map((f) => `    - ${f}`),
    "Only V<version>[__desc].sql and B<version>[__desc].sql are understood; Flyway may resolve",
    "other names (scripts, no extension) as migrations this check cannot compare. Rename or remove them.",
  ];
  if (files.some((f) => REPEATABLE.test(f))) {
    lines.push(
      "repeatable (R__) migrations are not supported by this check until description-clash checking exists",
      "(Flyway refuses two R__ files with the same description).",
    );
  }
  return lines.join("\n");
}

function walk(dir) {
  const out = [];
  for (const e of readdirSync(dir, { withFileTypes: true })) {
    if (e.isDirectory()) out.push(...walk(join(dir, e.name)));
    else out.push(e.name);
  }
  return out;
}

function cleanEnv() {
  const env = { ...process.env };
  for (const k of ["GIT_DIR", "GIT_INDEX_FILE", "GIT_WORK_TREE", "GIT_PREFIX"]) delete env[k];
  return env;
}

/** Basenames of every file under the migration directory (working tree, or `ref` via git). Throws on failure. */
export function listNames({ root, ref }) {
  if (ref === undefined) return walk(join(root, MIGRATION_DIR));
  const out = execFileSync(
    "git",
    ["ls-tree", "-r", "-z", "--name-only", ref, "--", `${MIGRATION_DIR}/`],
    {
      cwd: root,
      env: cleanEnv(),
      encoding: "utf8",
      stdio: ["ignore", "pipe", "pipe"],
    },
  );
  return out
    .split("\0") // -z: unquoted paths (git C-quotes non-ASCII names otherwise)
    .filter(Boolean)
    .map((p) => basename(p));
}

/** Returns { code, message }. */
export function run({ root, ref }) {
  const source = ref === undefined ? `working tree ${join(root, MIGRATION_DIR)}` : `ref ${ref}`;
  let names;
  try {
    names = listNames({ root, ref });
  } catch (e) {
    const detail = String(e.stderr || e.message).trim();
    return { code: 1, message: `Cannot list migrations in ${source}: ${detail}` };
  }
  if (!names.some((n) => parseVersion(n))) {
    return {
      code: 1,
      message: `Found no versioned migrations in ${source} (wrong ref or root?); refusing to pass`,
    };
  }
  const unrecognised = findUnrecognised(names);
  const clashes = findClashes(names);
  if (unrecognised.length > 0 || clashes.length > 0) {
    const parts = [];
    if (clashes.length > 0) parts.push(formatFailure(clashes, nextFreeVersion(names), source));
    if (unrecognised.length > 0) parts.push(formatUnrecognised(unrecognised, source));
    return { code: 1, message: parts.join("\n") };
  }
  return { code: 0, message: `OK: no duplicate migration versions in ${source}` };
}

function main(argv) {
  let root = join(dirname(fileURLToPath(import.meta.url)), "..");
  let ref;
  for (let i = 0; i < argv.length; i++) {
    if (argv[i] === "--ref" && argv[i + 1]) ref = argv[++i];
    else if (argv[i] === "--root" && argv[i + 1]) root = argv[++i];
    else {
      console.error(`Unknown or incomplete argument: ${argv[i]}`);
      return 2;
    }
  }
  const { code, message } = run({ root, ref });
  (code === 0 ? console.log : console.error)(message);
  return code;
}

if (process.argv[1] === fileURLToPath(import.meta.url)) process.exit(main(process.argv.slice(2)));
