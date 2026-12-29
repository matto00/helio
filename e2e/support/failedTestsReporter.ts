// HEL-2306: at the end of a run with failures, names the failed tests in one GitHub annotation, which the nightly
// run reads (scripts/nightly). Names only, no error text. Prints nothing when no test failed or tests are only listed.
import { relative } from "node:path";
import type { FullConfig, Reporter, Suite } from "@playwright/test/reporter";
import annotation from "../../scripts/nightly/annotation.cjs";

export default class FailedTestsReporter implements Reporter {
  private rootDir = "";
  private suite?: Suite;

  printsToStdio(): boolean {
    return false;
  }

  onBegin(config: FullConfig, suite: Suite): void {
    this.rootDir = config.rootDir;
    this.suite = suite;
  }

  onEnd(): void {
    const failed = (this.suite?.allTests() ?? []).filter((t) => t.outcome() === "unexpected");
    const command = annotation.commandFor(
      failed.map((t) => ({
        file: relative(this.rootDir, t.location.file),
        // titlePath: root, project, file, then the describe titles and the test's own.
        title: annotation.testName(t.titlePath().slice(3)),
      })),
    );
    if (command) process.stdout.write(`\n${command}\n`);
  }
}
