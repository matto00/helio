#!/usr/bin/env node
// HEL-2093: the e2e-only test hooks (the rate-window reset route) are enabled by the environment flag HELIO_E2E_TEST_HOOKS.
// The backend also refuses them on Cloud Run (K_SERVICE), but a deploy configuration must never name the flag at all.
// Fails when the flag appears (comments included) in any production-deploy file:
//   - .github/workflows/cd-*.yml          (the deploy workflows)
//   - .github/workflows/publish-*.yml     (publishing workflows)
//   - infra/**                            (deploy scripts, compose files, notes)
//   - Dockerfile, backend/Dockerfile      (whichever exist)
// ci.yml and e2e-slow.yml are deliberately NOT scanned: they only start the test backend through scripts/e2e-backend.sh.
// A missing root `.github/workflows` or `infra` directory, or an empty scan, is a failure (never a vacuous pass).
//
// Usage: node check-no-e2e-test-hooks-in-deploy.mjs [repoRoot]

import { existsSync, readdirSync, readFileSync, statSync } from "node:fs";
import { join, dirname, relative } from "node:path";
import { fileURLToPath } from "node:url";

export const FLAG = "HELIO_E2E_TEST_HOOKS";

function walk(dir, out) {
  for (const name of readdirSync(dir)) {
    const p = join(dir, name);
    if (statSync(p).isDirectory()) walk(p, out);
    else out.push(p);
  }
  return out;
}

/** The deploy-configuration files under `root` that the flag must not appear in. */
export function deployFiles(root) {
  const files = [];
  const wf = join(root, ".github/workflows");
  if (existsSync(wf)) {
    for (const f of readdirSync(wf))
      if (/^(cd|publish)-.*\.ya?ml$/.test(f)) files.push(join(wf, f));
  }
  const infra = join(root, "infra");
  if (existsSync(infra)) walk(infra, files);
  for (const f of ["Dockerfile", "backend/Dockerfile"])
    if (existsSync(join(root, f))) files.push(join(root, f));
  return files;
}

export function check(root) {
  const problems = [];
  if (!existsSync(join(root, ".github/workflows")))
    problems.push(".github/workflows: directory missing (nothing scanned)");
  if (!existsSync(join(root, "infra"))) problems.push("infra: directory missing (nothing scanned)");
  const files = deployFiles(root);
  if (files.length === 0) problems.push("no deploy configuration files found to scan");
  for (const f of files) {
    readFileSync(f, "utf8")
      .split("\n")
      .forEach((line, i) => {
        if (line.includes(FLAG))
          problems.push(
            `${relative(root, f)}:${i + 1}: names ${FLAG} (the e2e test hooks must never be enabled by deploy configuration)`,
          );
      });
  }
  return problems;
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  const root = process.argv[2] ?? join(dirname(fileURLToPath(import.meta.url)), "..");
  const problems = check(root);
  if (problems.length) {
    for (const p of problems) console.error(`FAIL ${p}`);
    process.exit(1);
  }
  console.log(
    `OK no deploy configuration names ${FLAG} (${deployFiles(root).length} files scanned)`,
  );
}
