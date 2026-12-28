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
  // A spawned child always runs with the forced-skip hook set, and a forced
  // run runs no case group (HEL-2298), so it never spawns probes of its own.
  const ranNoCase = (result) =>
    !result.stdout.includes("case: ") && !result.stdout.includes("  ok - ");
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
      "output carries the fatal-skip-in-CI token and names the skipped case there",
      forcedSkipCiResult.stderr.includes("FATAL SKIP IN CI") &&
        forcedSkipCiResult.stderr.includes("hel996-forced-skip-probe (no case ran)"),
      forcedSkipCiResult.stderr,
    );
    check("the forced run ran no case", ranNoCase(forcedSkipCiResult), forcedSkipCiResult.stdout);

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
      "summary still names the skipped case, and says no case ran",
      forcedSkipNoCiResult.stdout.includes(
        "OK WITH SKIPS (1 case(s) skipped: hel996-forced-skip-probe (no case ran))",
      ),
      forcedSkipNoCiResult.stdout,
    );
    check(
      "the forced run ran no case",
      ranNoCase(forcedSkipNoCiResult),
      forcedSkipNoCiResult.stdout,
    );
  }
}
