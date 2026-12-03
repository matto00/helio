// Case group of the credential-surface guard self-test (moved verbatim from the entry).
import { spawnSync } from "node:child_process";
import { check } from "./harness.mjs";
import { repoRoot, selfPath } from "./paths.mjs";

export function runHel996Cases() {
  // ── HEL-996 case 1 & 2: a forced skip is a hard failure when CI is set,
  //    and stays a non-fatal warning when CI is cleared. ──────────────────
  // Placed at the END of the try block, after every other case has cleaned
  // up: the spawned child re-plants the same fixed-path fixtures used above
  // in this same worktree, so its own `finally` would delete a still-live
  // parent plant if this ran interleaved (skeptic-design-1 note 1).
  //
  // The forced-skip hook (`HEL996_FORCE_SKIP_SELFTEST`) is ALSO the
  // recursion guard: only the top-level, non-forced run reaches this block
  // at all, so a spawned child -- which always runs with the hook set --
  // never re-spawns probes of its own (design.md Decision 4).
  if (!process.env.HEL996_FORCE_SKIP_SELFTEST) {
    console.log(
      "case: forced skip with CI set -> hard failure naming the skip and the fatal branch",
    );
    const forcedSkipCiResult = spawnSync("node", [selfPath], {
      cwd: repoRoot,
      encoding: "utf8",
      env: { ...process.env, HEL996_FORCE_SKIP_SELFTEST: "1", CI: "1" },
    });
    check(
      "forced skip with CI set exits non-zero",
      forcedSkipCiResult.status !== 0,
      `status=${forcedSkipCiResult.status} stderr=${forcedSkipCiResult.stderr}`,
    );
    check(
      "output names the synthetic skipped case",
      forcedSkipCiResult.stdout.includes("hel996-forced-skip-probe"),
      forcedSkipCiResult.stdout,
    );
    check(
      "output carries the fatal-skip-in-CI token",
      forcedSkipCiResult.stderr.includes("FATAL SKIP IN CI"),
      forcedSkipCiResult.stderr,
    );

    // ── HEL-996 case 2: the same forced skip stays a non-fatal warning when
    //    CI is cleared (the local-developer-running-as-root case). ──────────
    console.log("case: forced skip with CI cleared -> non-fatal, still names the skip");
    const forcedSkipEnvNoCi = { ...process.env, HEL996_FORCE_SKIP_SELFTEST: "1" };
    delete forcedSkipEnvNoCi.CI;
    const forcedSkipNoCiResult = spawnSync("node", [selfPath], {
      cwd: repoRoot,
      encoding: "utf8",
      env: forcedSkipEnvNoCi,
    });
    check(
      "forced skip with CI cleared exits zero",
      forcedSkipNoCiResult.status === 0,
      `status=${forcedSkipNoCiResult.status} stderr=${forcedSkipNoCiResult.stderr}`,
    );
    check(
      "output still names the synthetic skipped case",
      forcedSkipNoCiResult.stdout.includes("hel996-forced-skip-probe"),
      forcedSkipNoCiResult.stdout,
    );
  }
}
