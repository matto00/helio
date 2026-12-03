// Case group of the credential-surface guard self-test (moved verbatim from the entry).
import { mkdirSync, renameSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import {
  runScript,
  check,
  removeMcpPlantedSecret,
  removeDriftProbe,
  removeMutatedScript,
  runMutatedScript,
} from "./harness.mjs";
import { mcpRoot, mcpMovedRoot, mcpPlantedFile, driftProbeDir } from "./paths.mjs";

export function runHel956Cases() {
  // ── HEL-956 case 1: the `mcp` surface is genuinely scanned ──────────────
  console.log("case: baseline is green before planting an mcp secret literal");
  const mcpBaseline = runScript();
  check("baseline exits 0", mcpBaseline.status === 0, mcpBaseline.stderr);

  console.log("case: planted credential-shaped literal under helio-mcp/ -> FAIL");
  writeFileSync(
    mcpPlantedFile,
    'export const HEL956_SELFTEST_TOKEN = "helio_pat_' + "a".repeat(64) + '";\n',
  );
  const mcpSecretRed = runScript();
  check(
    "planted mcp secret literal fails the gate",
    mcpSecretRed.status === 1,
    mcpSecretRed.stderr,
  );
  check(
    "failure names the planted file and the credential-shaped-literal message",
    mcpSecretRed.stderr.includes(".hel956-selftest-secret.ts") &&
      mcpSecretRed.stderr.includes("credential-shaped"),
    mcpSecretRed.stderr,
  );

  console.log("case: removing the planted mcp secret literal -> PASS");
  removeMcpPlantedSecret();
  const mcpSecretGreen = runScript();
  check("gate passes again after removal", mcpSecretGreen.status === 0, mcpSecretGreen.stderr);

  // ── HEL-956 permanent case: the bcrypt/email checks (newly applied to the
  //    mcp surface, previously fixture-only) are genuinely wired there too,
  //    not just declared in the SURFACES table. ───────────────────────────
  console.log("case: planted real-looking email under helio-mcp/ -> FAIL");
  writeFileSync(
    mcpPlantedFile,
    "// HEL-956 selftest: qa-fixture@examplecorp.com should never pass on the mcp surface\n",
  );
  const mcpEmailRed = runScript();
  check(
    "planted non-placeholder email on mcp surface fails the gate",
    mcpEmailRed.status === 1,
    mcpEmailRed.stderr,
  );
  check(
    "failure names the planted file and 'non-placeholder domain'",
    mcpEmailRed.stderr.includes(".hel956-selftest-secret.ts") &&
      mcpEmailRed.stderr.includes("non-placeholder domain"),
    mcpEmailRed.stderr,
  );

  console.log("case: removing the planted mcp email -> PASS");
  removeMcpPlantedSecret();
  const mcpEmailGreen = runScript();
  check("gate passes again after removal", mcpEmailGreen.status === 0, mcpEmailGreen.stderr);

  // ── HEL-956 case 2: an unacknowledged top-level directory fails the drift
  //    guard (must be non-dot-prefixed, or the guard skips it — design.md
  //    Decision 5 / CR2 — which would make this case vacuously green). ────
  console.log("case: baseline is green before planting the drift probe directory");
  const driftBaseline = runScript();
  check("baseline exits 0", driftBaseline.status === 0, driftBaseline.stderr);

  console.log("case: planted unacknowledged top-level directory -> FAIL (coverage drift)");
  mkdirSync(driftProbeDir, { recursive: true });
  writeFileSync(join(driftProbeDir, "placeholder.txt"), "hel956 selftest drift probe\n");
  const driftRed = runScript();
  check("planted top-level directory fails the gate", driftRed.status === 1, driftRed.stderr);
  check(
    "failure names the directory and the COVERAGE DRIFT message",
    driftRed.stderr.includes("hel956-selftest-drift-probe") &&
      driftRed.stderr.includes("COVERAGE DRIFT"),
    driftRed.stderr,
  );

  console.log("case: removing the drift probe directory -> PASS");
  removeDriftProbe();
  const driftGreen = runScript();
  check("gate passes again after removal", driftGreen.status === 0, driftGreen.stderr);

  // ── HEL-956 case 3: a declared surface matching zero files fails loudly
  //    (vacuity). Renames helio-mcp/ aside rather than relocating tracked
  //    source under active edit — this is the riskiest step, so it runs
  //    last and is restored both here and idempotently at startup. ────────
  console.log("case: baseline is green before renaming helio-mcp/ aside");
  const vacuityBaseline = runScript();
  check("baseline exits 0", vacuityBaseline.status === 0, vacuityBaseline.stderr);

  console.log("case: helio-mcp/ renamed aside -> FAIL (vacuous surface), not coverage drift");
  renameSync(mcpRoot, mcpMovedRoot);
  const vacuityRed = runScript();
  check(
    "mcp surface matching zero files fails the gate",
    vacuityRed.status === 1,
    vacuityRed.stderr,
  );
  check(
    // While renamed aside, helio-mcp-hel956-selftest-moved/ is itself an
    // unacknowledged top-level directory, so the run would ALSO fail the
    // drift check. Assert on the VACUOUS SURFACE message specifically
    // (design.md Decision 5) so this case proves the vacuity path, not
    // merely a non-zero exit that could be explained by drift instead.
    "failure names the mcp surface and the VACUOUS SURFACE message",
    vacuityRed.stderr.includes('"mcp"') && vacuityRed.stderr.includes("VACUOUS SURFACE"),
    vacuityRed.stderr,
  );

  console.log("case: restoring helio-mcp/ -> PASS");
  renameSync(mcpMovedRoot, mcpRoot);
  const vacuityGreen = runScript();
  check(
    "gate passes again after restoring helio-mcp/",
    vacuityGreen.status === 0,
    vacuityGreen.stderr,
  );

  // ── HEL-956 case 4 (skeptic-final-1.md CR1-3): `assertSurfacesValid`
  //    rejects a malformed SURFACES table before any scan runs. Run against
  //    a MUTATED COPY of the real script (never the shipped file) so the
  //    real one is never touched by these cases. ─────────────────────────
  console.log("case: SURFACES entry with an unrecognized check name -> throws (CR1)");
  const unknownCheckResult = runMutatedScript(
    'checks: ["secretLiteral", "bcrypt", "email"],',
    'checks: ["secretLiterals", "bcrypt", "email"],',
  );
  check(
    "unrecognized check name crashes the mutated copy",
    unknownCheckResult.status !== 0,
    `status=${unknownCheckResult.status} stderr=${unknownCheckResult.stderr}`,
  );
  check(
    "error names the unrecognized check",
    unknownCheckResult.stderr.includes('unrecognized check "secretLiterals"'),
    unknownCheckResult.stderr,
  );
  removeMutatedScript();

  console.log("case: SURFACES entry with an empty checks array -> throws (CR1)");
  const emptyChecksResult = runMutatedScript(
    'checks: ["secretLiteral", "bcrypt", "email"],',
    "checks: [],",
  );
  check(
    "empty checks array crashes the mutated copy",
    emptyChecksResult.status !== 0,
    `status=${emptyChecksResult.status} stderr=${emptyChecksResult.stderr}`,
  );
  check(
    'error names the empty "checks" array',
    emptyChecksResult.stderr.includes('empty "checks" array'),
    emptyChecksResult.stderr,
  );
  removeMutatedScript();

  console.log("case: SURFACES entry with a duplicate id -> throws (CR2)");
  const duplicateIdResult = runMutatedScript(
    '{ id: "fixture", root: fixtureRoot, include: "allNonBinary", checks: ["bcrypt", "email"] },',
    '{ id: "fixture", root: fixtureRoot, include: "allNonBinary", checks: ["bcrypt", "email"] },\n' +
      '  { id: "fixture", root: mcpRoot, include: "allNonBinary", checks: ["bcrypt", "email"] },',
  );
  check(
    "duplicate id crashes the mutated copy",
    duplicateIdResult.status !== 0,
    `status=${duplicateIdResult.status} stderr=${duplicateIdResult.stderr}`,
  );
  check(
    "error names the duplicate id",
    duplicateIdResult.stderr.includes('duplicate id "fixture"'),
    duplicateIdResult.stderr,
  );
  removeMutatedScript();

  // Coverage control: the mutation harness itself must produce a genuinely
  // unmodified, passing run when given a no-op replacement — otherwise a
  // bug in `runMutatedScript` (e.g. matching the wrong occurrence) could
  // make every case above vacuously "pass" for the wrong reason.
  console.log("case: mutation harness with a no-op replacement -> still green");
  const noOpResult = runMutatedScript(
    'checks: ["secretLiteral", "bcrypt", "email"],',
    'checks: ["secretLiteral", "bcrypt", "email"],',
  );
  check("no-op-mutated copy still passes", noOpResult.status === 0, noOpResult.stderr);
  removeMutatedScript();
}
