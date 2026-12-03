import { record, A, B } from "./harness.mjs";
import { HOME, del } from "./uploads.mjs";

// --- HEL-1817: a post-commit failure never escapes; the registry is cleared once the delete committed -------
{
  const failOne = (p) => {
    if (p.endsWith(B.id)) throw new Error(`cannot remove ${p}`);
  };
  const run = (extra) => {
    const calls = [];
    const logs = [];
    const result = (() => {
      try {
        return del([A, B], {
          psql: () => {
            calls.push("psql");
            return [];
          },
          dotEnv: {},
          processEnv: { HELIO_UPLOADS_ROOT: "/uploads-root" },
          homedir: HOME,
          isSymlink: () => false,
          remove: (p) => {
            calls.push("rm");
            failOne(p);
          },
          log: (m) => logs.push(m),
          ...extra,
        });
      } catch (e) {
        return { threw: String(e && e.message) };
      }
    })();
    return { calls, logs, result };
  };
  const one = run({});
  record(
    "run: a failing folder is counted, the other is still attempted, nothing escapes",
    one.result.threw === undefined &&
      one.result.failed === 1 &&
      one.result.total === 2 &&
      one.calls.join(",") === "psql,rm,rm",
    JSON.stringify(one),
  );
  record(
    "run: the log line carries the failed count and no path or id",
    one.logs.length === 1 &&
      /removed \d+ of 2 conversation folders, 1 failed/.test(one.logs[0]) &&
      !one.logs[0].includes("/") &&
      !one.logs[0].includes(B.id),
    one.logs.join("|"),
  );
  const rootFail = run({
    processEnv: new Proxy(
      {},
      {
        get() {
          throw new Error("root resolution broke");
        },
      },
    ),
  });
  record(
    "run: a root-resolution failure after the commit counts every folder as failed",
    rootFail.calls.join(",") === "psql" &&
      rootFail.result.threw === undefined &&
      rootFail.result.failed === 2 &&
      rootFail.result.removed === 0,
    JSON.stringify(rootFail),
  );
}
