#!/usr/bin/env node
// Self-test for check-no-e2e-test-hooks-in-deploy.mjs: the real repo passes, and a mention planted in each kind of
// deploy file (workflow, infra script, Dockerfile) fails with the file named. Fixtures are built in a temp dir.
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";
import { check, FLAG } from "./check-no-e2e-test-hooks-in-deploy.mjs";

const root = join(dirname(fileURLToPath(import.meta.url)), "..");
let failed = 0;
function expect(name, problems, substr) {
  const ok = substr === null ? problems.length === 0 : problems.some((p) => p.includes(substr));
  console.log(`${ok ? "PASS" : "FAIL"} ${name}${ok ? "" : ` -- got ${JSON.stringify(problems)}`}`);
  if (!ok) failed++;
}

expect("control: the real repository passes", check(root), null);

function fixture(extra = {}) {
  const dir = mkdtempSync(join(tmpdir(), "hooks-scan-"));
  mkdirSync(join(dir, ".github/workflows"), { recursive: true });
  mkdirSync(join(dir, "infra"), { recursive: true });
  writeFileSync(join(dir, ".github/workflows/cd-backend.yml"), "name: cd\n");
  writeFileSync(
    join(dir, ".github/workflows/ci.yml"),
    `name: ci\n# ${FLAG} is only ever set by scripts/e2e-backend.sh\n`,
  );
  writeFileSync(join(dir, "infra/deploy-backend.sh"), "#!/bin/sh\n");
  writeFileSync(join(dir, "Dockerfile"), "FROM scratch\n");
  for (const [rel, text] of Object.entries(extra)) {
    mkdirSync(dirname(join(dir, rel)), { recursive: true });
    writeFileSync(join(dir, rel), text);
  }
  return dir;
}

const cases = [
  [
    "planted in a deploy workflow flag",
    { ".github/workflows/cd-backend.yml": `flags: --update-env-vars=${FLAG}=true\n` },
    "cd-backend.yml:1",
  ],
  [
    "planted in a deploy workflow comment",
    { ".github/workflows/cd-frontend.yml": `# ${FLAG}\n` },
    "cd-frontend.yml:1",
  ],
  [
    "planted in an infra script",
    { "infra/deploy-backend.sh": `#!/bin/sh\nexport ${FLAG}=true\n` },
    "deploy-backend.sh:2",
  ],
  [
    "planted in a nested infra file",
    { "infra/rulesets/x.json": `{"env":"${FLAG}"}\n` },
    "x.json:1",
  ],
  ["planted in the Dockerfile", { Dockerfile: `FROM scratch\nENV ${FLAG}=true\n` }, "Dockerfile:2"],
  [
    "planted in backend/Dockerfile",
    { "backend/Dockerfile": `ENV ${FLAG}=true\n` },
    "backend/Dockerfile:1",
  ],
];
for (const [name, files, where] of cases) {
  const dir = fixture(files);
  try {
    expect(`mutation: ${name}`, check(dir), where);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
}

{
  const dir = fixture();
  try {
    expect("control: ci.yml may name the flag (it is not a deploy file)", check(dir), null);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
}

{
  const dir = mkdtempSync(join(tmpdir(), "hooks-scan-empty-"));
  try {
    expect("an empty tree is a failure, never a vacuous pass", check(dir), "nothing scanned");
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
}

if (failed) {
  console.error(`${failed} selftest case(s) failed`);
  process.exit(1);
}
console.log("check-no-e2e-test-hooks-in-deploy selftest: all cases passed");
